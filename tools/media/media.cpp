extern "C" {
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavformat/avformat.h>
#include <libavutil/avstring.h>
#include <libavutil/imgutils.h>
#include <libavutil/pixdesc.h>
#include <libavutil/time.h>
}

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <deque>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#ifdef _WIN32
#define EXPORT extern "C" __declspec(dllexport)
#else
#define EXPORT extern "C" __attribute__((visibility("default")))
#endif

namespace {

using Output = int (*)(int, const uint8_t *, int);
using std::string;
using std::to_string;
constexpr AVRational micros{1, AV_TIME_BASE};
constexpr AVRational samples{1, 48000};

void check(int result, const char *what) {
    if (result >= 0) return;
    char error[AV_ERROR_MAX_STRING_SIZE]{};
    av_strerror(result, error, sizeof error);
    throw std::runtime_error(string(what) + ": " + error);
}

template<class T>
T *require(T *value, const char *what) {
    if (!value) throw std::runtime_error(what);
    return value;
}

struct Options {
    AVDictionary *values = nullptr;
    ~Options() { av_dict_free(&values); }
    void set(const char *name, const string &value) {
        check(av_dict_set(&values, name, value.c_str(), 0), name);
    }
};

struct Frame {
    AVFrame *ptr = require(av_frame_alloc(), "Frame allocation failed");
    ~Frame() { av_frame_free(&ptr); }
};

struct Packet {
    AVPacket *ptr = require(av_packet_alloc(), "Packet allocation failed");
    ~Packet() { av_packet_free(&ptr); }
};

struct Buffer {
    AVIOContext *io = nullptr;
    ~Buffer() {
        if (io) av_freep(&io->buffer);
        avio_context_free(&io);
    }

    void open(void *user, int (*read)(void *, uint8_t *, int), int (*write)(void *, const uint8_t *, int)) {
        auto *data = require(static_cast<uint8_t *>(av_malloc(32768)), "I/O allocation failed");
        io = avio_alloc_context(data, 32768, write != nullptr, user, read, write, nullptr);
        if (!io) {
            av_free(data);
            throw std::bad_alloc();
        }
    }
};

struct Graph {
    AVFilterGraph *graph = require(avfilter_graph_alloc(), "Filter allocation failed");
    AVFilterContext *source = nullptr;
    AVFilterContext *sink = nullptr;
    ~Graph() { avfilter_graph_free(&graph); }

    AVFilterContext *filter(const char *name, const char *args) {
        AVFilterContext *context = nullptr;
        auto *type = require(avfilter_get_by_name(name), name);
        check(avfilter_graph_create_filter(&context, type, name, args, nullptr, graph), name);
        return context;
    }

    void connect(bool video, const string &filters) {
        sink = filter(video ? "buffersink" : "abuffersink", nullptr);
        AVFilterInOut *inputs = avfilter_inout_alloc();
        AVFilterInOut *outputs = source ? avfilter_inout_alloc() : nullptr;
        if (!inputs || (source && !outputs)) {
            avfilter_inout_free(&inputs);
            avfilter_inout_free(&outputs);
            throw std::bad_alloc();
        }
        inputs->name = av_strdup("out");
        inputs->filter_ctx = sink;
        if (outputs) {
            outputs->name = av_strdup("in");
            outputs->filter_ctx = source;
        }
        int status = avfilter_graph_parse_ptr(graph, filters.c_str(), &inputs, &outputs, nullptr);
        bool linked = !inputs && !outputs;
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        check(status, "Media filters");
        if (!linked) throw std::runtime_error("Unconnected filters");
        check(avfilter_graph_config(graph, nullptr), "Media filter configuration");
    }
};

struct Stream {
    AVStream *input = nullptr;
    AVStream *output = nullptr;
    AVCodecContext *decoder = nullptr;
    AVCodecContext *encoder = nullptr;
    Graph graph;
    Frame decoded, filtered;
    int64_t count = 0;
    bool done = false;

    ~Stream() {
        avcodec_free_context(&decoder);
        avcodec_free_context(&encoder);
    }

    void open(AVStream *stream, int threads) {
        input = stream;
        auto *codec = require(avcodec_find_decoder(input->codecpar->codec_id), "Unsupported disc codec");
        decoder = require(avcodec_alloc_context3(codec), "Decoder allocation failed");
        check(avcodec_parameters_to_context(decoder, input->codecpar), "Disc parameters");
        decoder->pkt_timebase = input->time_base;
        decoder->log_level_offset = AV_LOG_INFO - AV_LOG_FATAL;
        decoder->thread_count = threads;
        graph.graph->nb_threads = threads;
        check(avcodec_open2(decoder, codec, nullptr), "Disc decoder");
    }

    bool video() const { return input->codecpar->codec_type == AVMEDIA_TYPE_VIDEO; }
};

struct Subtitle {
    AVSubtitle image{};
    int64_t start = 0, end = 0;
    ~Subtitle() { avsubtitle_free(&image); }
};

struct Disc {
    Output send;
    const uint8_t *data;
    int remaining;
    string encoder;
    int height, fps, kbps, start, preroll, trim, threads;
    double seconds;
    bool bluray, cd, scan;
    AVFormatContext *input = nullptr;
    AVFormatContext *mux = nullptr;
    Buffer in, out;
    Packet packet, encoded;
    Stream video, audio, subtitle;
    std::deque<Subtitle> pictures;
    std::vector<uint8_t> rgb;
    int64_t lastPoll = 0;

    Disc(Output send, const uint8_t *data, int size, const char *encoder, int height, int fps, int kbps,
         int start, int preroll, int trim, int threads, double seconds, bool scan)
        : send(send), data(data), remaining(size), encoder(encoder), height(height), fps(fps), kbps(kbps),
          start(start), preroll(preroll), trim(trim), threads(threads), seconds(seconds),
          bluray(size && trim < 0), cd(trim >= 0), scan(scan) {}

    ~Disc() {
        avformat_close_input(&input);
        avformat_free_context(mux);
    }

    static int interrupt(void *opaque) {
        auto &disc = *static_cast<Disc *>(opaque);
        int64_t now = av_gettime_relative();
        if (now - disc.lastPoll < 20000) return 0;
        disc.lastPoll = now;
        return !disc.send(0, nullptr, 0);
    }

    static int read(void *opaque, uint8_t *dst, int size) {
        auto &disc = *static_cast<Disc *>(opaque);
        int bytes = std::min(size, disc.remaining);
        if (!bytes) return AVERROR_EOF;
        std::memcpy(dst, disc.data, bytes);
        disc.remaining -= bytes;
        disc.data += bytes;
        return bytes;
    }

    static int write(void *opaque, const uint8_t *src, int size) {
        return static_cast<Disc *>(opaque)->send(1, src, size) ? size : AVERROR_EXIT;
    }

    void open(const char *path, int title) {
        input = require(avformat_alloc_context(), "Demuxer allocation failed");
        input->interrupt_callback = {interrupt, this};
        Options options;
        if (cd || bluray) {
            in.open(this, read, nullptr);
            input->pb = in.io;
            input->flags |= AVFMT_FLAG_CUSTOM_IO;
            path = "pipe:0";
            if (cd) {
                options.set("sample_rate", "44100");
                options.set("ch_layout", "stereo");
            } else {
                options.set("safe", "0");
                options.set("segment_time_metadata", "1");
                options.set("protocol_whitelist", "file,pipe");
            }
        } else {
            options.set("title", to_string(std::max(0, title)));
        }
        auto *type = require(av_find_input_format(cd ? "s16le" : bluray ? "concat" : "dvdvideo"), "Disc demuxer missing");
        check(avformat_open_input(&input, path, type, &options.values), "Opening the disc");
        check(avformat_find_stream_info(input, nullptr), "Reading disc streams");
    }

    void probe() {
        string json = "{\"format\":{\"duration\":" + to_string(double(input->duration) / AV_TIME_BASE) + "},\"streams\":[";
        for (unsigned i = 0; i < input->nb_streams; ++i) {
            AVStream *stream = input->streams[i];
            auto *p = stream->codecpar;
            const char *type = av_get_media_type_string(p->codec_type);
            auto *tag = av_dict_get(stream->metadata, "language", nullptr, 0);
            string language = tag ? tag->value : "";
            if (language.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ-") != string::npos)
                language.clear();
            if (i) json += ",";
            json += string("{\"codec_type\":\"") + (type ? type : "unknown") + "\",\"codec_name\":\"" +
                    avcodec_get_name(p->codec_id) + "\",\"channels\":" + to_string(p->ch_layout.nb_channels) +
                    ",\"avg_frame_rate\":\"" + to_string(stream->avg_frame_rate.num) + "/" + to_string(stream->avg_frame_rate.den) +
                    "\",\"field_order\":\"" + (p->field_order == AV_FIELD_PROGRESSIVE ? "progressive" : "") +
                    "\",\"tags\":{\"language\":\"" + language + "\"}}";
        }
        json += "]}";
        send(1, reinterpret_cast<const uint8_t *>(json.data()), json.size());
    }

    void setup(Stream &s, int width, int rows) {
        bool picture = &s == &video;
        const char *name = picture ? encoder.c_str() : "ac3";
        auto *codec = require(avcodec_find_encoder_by_name(name), name);
        auto *ctx = s.encoder = require(avcodec_alloc_context3(codec), "Encoder allocation failed");
        Options options;
        if (picture) {
            ctx->width = width;
            ctx->height = rows;
            ctx->pix_fmt = encoder == "h264_qsv" ? AV_PIX_FMT_NV12 : AV_PIX_FMT_YUV420P;
            ctx->time_base = {1, fps};
            ctx->framerate = {fps, 1};
            ctx->sample_aspect_ratio = {1, 1};
            ctx->max_b_frames = 0;
            ctx->gop_size = fps * 2;
            ctx->bit_rate = ctx->rc_max_rate = kbps * 1000;
            ctx->rc_buffer_size = kbps * 2000;
            if (encoder == "libx264") {
                ctx->thread_count = 4;
                options.set("preset", "veryfast");
            } else if (encoder == "h264_nvenc") {
                options.set("preset", "p4");
                options.set("rc", "cbr");
                options.set("forced-idr", "1");
            } else if (encoder == "h264_videotoolbox") {
                options.set("realtime", "1");
            } else {
                options.set("forced_idr", "1");
            }
        } else {
            ctx->bit_rate = 192000;
            ctx->sample_rate = 48000;
            ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
            av_channel_layout_default(&ctx->ch_layout, 2);
            ctx->time_base = samples;
        }
        check(avcodec_open2(ctx, codec, &options.values), name);
        if (!mux) return;
        s.output = require(avformat_new_stream(mux, nullptr), "MPEG-TS stream allocation failed");
        check(avcodec_parameters_from_context(s.output->codecpar, ctx), "MPEG-TS parameters");
        s.output->time_base = ctx->time_base;
    }

    void output() {
        check(avformat_alloc_output_context2(&mux, nullptr, "mpegts", nullptr), "MPEG-TS muxer");
        out.open(this, nullptr, write);
        mux->pb = out.io;
        mux->max_delay = 0;
        mux->flags |= AVFMT_FLAG_CUSTOM_IO;
        mux->output_ts_offset = int64_t(start) * AV_TIME_BASE;
        if (video.input) {
            auto *ctx = video.decoder;
            AVRational sar = av_guess_sample_aspect_ratio(input, video.input, nullptr);
            double ratio = sar.num > 0 && sar.den > 0 ? av_q2d(sar) : 1.0;
            if (ctx->height <= 0 || ctx->width <= 0) throw std::runtime_error("No video size");
            double width = height * ratio * ctx->width / ctx->height;
            if (width < 2 || width > 8192) throw std::runtime_error("Invalid disc aspect ratio");
            setup(video, int(width / 2) * 2, height);
        }
        if (audio.input) setup(audio, 0, 0);
        Options options;
        options.set("mpegts_flags", "+resend_headers+initial_discontinuity");
        check(avformat_write_header(mux, &options.values), "MPEG-TS header");
    }

    void filters(Stream &s, AVFrame *frame) {
        auto &g = s.graph;
        auto tb = s.input->time_base;
        string time = to_string(tb.num) + "/" + to_string(tb.den);
        string chain;
        if (s.video()) {
            auto rate = av_guess_frame_rate(input, s.input, frame);
            string args = "video_size=" + to_string(frame->width) + "x" + to_string(frame->height) +
                    ":pix_fmt=" + to_string(frame->format) + ":time_base=" + time + ":pixel_aspect=1/1" +
                    ":colorspace=" + to_string(frame->colorspace) + ":range=" + to_string(frame->color_range);
            if (rate.num > 0 && rate.den > 0) args += ":frame_rate=" + to_string(rate.num) + "/" + to_string(rate.den);
            g.source = g.filter("buffer", args.c_str());
            if (bluray) chain = "select=concatdec_select,";
            if (scan) {
                chain += "fps=10:start_time=0,scale=96:54,format=rgb24";
            } else {
                chain += "bwdif=deint=interlaced,scale=" + to_string(s.encoder->width) + ":" + to_string(height) +
                        ",setsar=1,fps=" + to_string(fps) + ",setpts=PTS-STARTPTS,format=" +
                        av_get_pix_fmt_name(s.encoder->pix_fmt);
            }
        } else {
            char layout[256]{};
            if (frame->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC)
                av_channel_layout_default(&frame->ch_layout, frame->ch_layout.nb_channels);
            check(av_channel_layout_describe(&frame->ch_layout, layout, sizeof layout), "Channel layout");
            string args = "time_base=" + time + ":sample_rate=" + to_string(frame->sample_rate) +
                    ":sample_fmt=" + av_get_sample_fmt_name(AVSampleFormat(frame->format)) + ":channel_layout=" + layout;
            g.source = g.filter("abuffer", args.c_str());
            if (bluray) chain = "aselect=concatdec_select,";
            if (scan) {
                chain += "aresample=48000:async=1:min_hard_comp=0.01:first_pts=0,aformat=sample_fmts=s16:channel_layouts=stereo";
            } else {
                if (cd) chain += "aresample=48000,atrim=start_sample=" + to_string(trim) + ",asetpts=PTS-STARTPTS,";
                else chain += "asetpts=PTS-STARTPTS,aresample=48000:async=1:first_pts=0,";
                if (bluray || cd) chain += "apad,atrim=duration=" + to_string(seconds) + ",";
                chain += "asetpts=PTS+256/48000/TB,aformat=sample_fmts=fltp:channel_layouts=stereo";
            }
        }
        g.connect(s.video(), chain);
        if (!s.video()) av_buffersink_set_frame_size(g.sink, scan ? 4800 : s.encoder->frame_size);
    }

    void encode(Stream &s, AVFrame *frame) {
        if (frame) {
            if (s.video()) {
                frame->pts = s.count++;
                frame->pict_type = frame->pts % (fps * 4) == 0 ? AV_PICTURE_TYPE_I : AV_PICTURE_TYPE_NONE;
                frame->duration = 1;
            } else {
                frame->pts = s.count + 256;
                s.count += frame->nb_samples;
            }
        }
        check(avcodec_send_frame(s.encoder, frame), s.encoder->codec->name);
        for (;;) {
            auto *pkt = encoded.ptr;
            int status = avcodec_receive_packet(s.encoder, pkt);
            if (status == AVERROR(EAGAIN) || status == AVERROR_EOF) break;
            check(status, s.encoder->codec->name);
            av_packet_rescale_ts(pkt, s.encoder->time_base, s.output->time_base);
            pkt->stream_index = s.output->index;
            check(av_interleaved_write_frame(mux, pkt), "Writing MPEG-TS");
            check(out.io->error, "Disc stream");
        }
    }

    void drain(Stream &s) {
        auto *frame = s.filtered.ptr;
        while (!s.done) {
            int status = av_buffersink_get_frame(s.graph.sink, frame);
            if (status == AVERROR(EAGAIN) || status == AVERROR_EOF) return;
            check(status, "Filtering the disc");
            if (scan) {
                if (s.video()) {
                    rgb.resize(96 * 54 * 3);
                    check(av_image_copy_to_buffer(rgb.data(), rgb.size(), frame->data, frame->linesize,
                                                  AV_PIX_FMT_RGB24, 96, 54, 1), "Reading pixels");
                    if (!send(3, rgb.data(), rgb.size())) throw std::runtime_error("Scan cancelled");
                } else if (!send(2, frame->data[0], frame->nb_samples * 4)) {
                    throw std::runtime_error("Scan cancelled");
                }
            } else {
                encode(s, frame);
                s.done = s.count >= std::llround(seconds * (s.video() ? fps : 48000));
            }
            av_frame_unref(frame);
        }
    }

    void readSubtitle(AVPacket *pkt) {
        pictures.emplace_back();
        auto &sub = pictures.back();
        int got = 0;
        int result = avcodec_decode_subtitle2(subtitle.decoder, &sub.image, &got, pkt);
        if (result < 0 || !got) {
            pictures.pop_back();
            return;
        }
        int64_t pts = sub.image.pts == AV_NOPTS_VALUE ? av_rescale_q(pkt->pts, subtitle.input->time_base, micros) : sub.image.pts;
        sub.start = pts + int64_t(sub.image.start_display_time) * 1000;
        sub.end = pts + int64_t(sub.image.end_display_time) * 1000;
        if (pictures.size() > 128) pictures.pop_front();
    }

    void overlay(AVFrame *frame) {
        int64_t pts = av_rescale_q(frame->pts, video.input->time_base, micros);
        while (pictures.size() > 1 && pictures[1].start <= pts) pictures.pop_front();
        if (pictures.empty() || pictures.front().start > pts || pictures.front().end <= pts) return;
        auto &sub = pictures.front().image;
        if (!sub.num_rects) return;
        if (frame->format != AV_PIX_FMT_YUV420P && frame->format != AV_PIX_FMT_YUVJ420P &&
                frame->format != AV_PIX_FMT_YUV420P10LE) throw std::runtime_error("Unsupported subtitle pixel format");
        check(av_frame_make_writable(frame), "Subtitle overlay");
        for (unsigned i = 0; i < sub.num_rects; ++i) {
            AVSubtitleRect *r = sub.rects[i];
            if (r->type != SUBTITLE_BITMAP || !r->data[0] || !r->data[1]) continue;
            for (int y = 0; y < r->h; ++y) {
                int row = r->y + y;
                if (row < 0 || row >= frame->height) continue;
                for (int x = 0; x < r->w; ++x) {
                    int col = r->x + x;
                    if (col < 0 || col >= frame->width) continue;
                    int index = r->data[0][y * r->linesize[0] + x];
                    if (index >= r->nb_colors) continue;
                    uint32_t color;
                    std::memcpy(&color, r->data[1] + index * 4, sizeof color);
                    int a = color >> 24;
                    if (!a) continue;
                    int red = (color >> 16) & 255, green = (color >> 8) & 255, blue = color & 255;
                    int values[] = {16 + ((66 * red + 129 * green + 25 * blue + 128) >> 8),
                                    128 + ((-38 * red - 74 * green + 112 * blue + 128) >> 8),
                                    128 + ((112 * red - 94 * green - 18 * blue + 128) >> 8)};
                    for (int plane = 0; plane < 3; ++plane) {
                        if (plane && ((col | row) & 1)) continue;
                        auto *line = frame->data[plane] + (row >> (plane != 0)) * frame->linesize[plane];
                        int at = col >> (plane != 0);
                        if (frame->format == AV_PIX_FMT_YUV420P10LE) {
                            auto &v = reinterpret_cast<uint16_t *>(line)[at];
                            v = (v * (255 - a) + values[plane] * 4 * a) / 255;
                        } else {
                            line[at] = (line[at] * (255 - a) + values[plane] * a) / 255;
                        }
                    }
                }
            }
        }
    }

    void decode(Stream &s, AVPacket *pkt) {
        if (!s.input || s.done) return;
        int status = avcodec_send_packet(s.decoder, pkt);
        if (status == AVERROR_INVALIDDATA && bluray) return;
        check(status, "Reading disc packets");
        while (!s.done) {
            AVFrame *frame = s.decoded.ptr;
            status = avcodec_receive_frame(s.decoder, frame);
            if (status == AVERROR(EAGAIN) || status == AVERROR_EOF) break;
            if (status == AVERROR_INVALIDDATA && bluray) continue;
            check(status, "Decoding disc frame");
            frame->pts = frame->best_effort_timestamp;
            if (subtitle.input && s.video()) overlay(frame);
            if (frame->pts != AV_NOPTS_VALUE) {
                int64_t offset = bluray ? int64_t(preroll) * AV_TIME_BASE :
                        (input->start_time == AV_NOPTS_VALUE ? 0 : input->start_time) + int64_t(start) * AV_TIME_BASE;
                frame->pts -= av_rescale_q(offset, micros, s.input->time_base);
            }
            if (!s.graph.source) filters(s, frame);
            check(av_buffersrc_add_frame_flags(s.graph.source, frame, 0), "Feeding disc filter");
            av_frame_unref(frame);
            drain(s);
        }
    }

    void finish(Stream &s) {
        if (!s.input) return;
        decode(s, nullptr);
        if (!s.graph.source) throw std::runtime_error("The title contained no decodable frames");
        if (!s.done) {
            check(av_buffersrc_add_frame_flags(s.graph.source, nullptr, 0), "End of disc");
            drain(s);
        }
        if (!scan) encode(s, nullptr);
    }

    void convert(int sound, int sub) {
        for (unsigned i = 0; i < input->nb_streams; ++i) {
            auto *stream = input->streams[i];
            auto type = stream->codecpar->codec_type;
            if (type == AVMEDIA_TYPE_VIDEO && !video.input) video.open(stream, threads);
            if (type == AVMEDIA_TYPE_AUDIO && sound-- == 0) audio.open(stream, threads);
            if (type == AVMEDIA_TYPE_SUBTITLE && sub-- == 0) subtitle.open(stream, 1);
        }
        if (!cd && !video.input) throw std::runtime_error("No disc video stream");
        if (cd && !audio.input) throw std::runtime_error("No CD samples");
        if (!scan) output();
        if (!cd && !bluray && start) {
            int64_t time = int64_t(start) * AV_TIME_BASE + (input->start_time == AV_NOPTS_VALUE ? 0 : input->start_time);
            check(avformat_seek_file(input, -1, INT64_MIN, time, INT64_MAX, 0), "Seeking the DVD");
        }
        auto *pkt = packet.ptr;
        while ((video.input && !video.done) || (audio.input && !audio.done)) {
            if (interrupt(this)) throw std::runtime_error("Disc reading cancelled");
            int status = av_read_frame(input, pkt);
            if (status == AVERROR_EOF) break;
            check(status, "Reading the disc");
            AVStream *s = input->streams[pkt->stream_index];
            if (s == video.input) decode(video, pkt);
            else if (s == audio.input) decode(audio, pkt);
            else if (s == subtitle.input) readSubtitle(pkt);
            av_packet_unref(pkt);
        }
        finish(video);
        finish(audio);
        if (!scan) {
            check(av_write_trailer(mux), "Finishing MPEG-TS");
            avio_flush(out.io);
            check(out.io->error, "Disc stream");
        }
    }
};

template<class F>
int run(F action, char *error, int size) {
    try {
        action();
        return 0;
    } catch (const std::exception &e) {
        std::snprintf(error, size, "%s", e.what());
    } catch (...) {
        std::snprintf(error, size, "Media library error");
    }
    return -1;
}

} // namespace

EXPORT int cms_disc(int operation, const char *path, int title, const uint8_t *data, int length, const char *encoder,
                    int height, int fps, int kbps, int sound, int subtitle, int start, double seconds, int preroll,
                    int trim, int threads, Output send, char *error, int size) {
    return run([&] {
        Disc disc(send, data, length, encoder, height, fps, kbps, start, preroll, trim, threads, seconds, operation == 2);
        if (operation == 3) {
            disc.setup(disc.video, 1920, 1080);
            return;
        }
        disc.open(path, title);
        if (operation == 0) disc.probe();
        else disc.convert(sound, subtitle);
    }, error, size);
}

EXPORT int cms_screen(const char *filters, int width, int height, Output send, char *error, int size) {
    return run([&] {
        Graph graph;
        graph.graph->nb_threads = 4;
        graph.connect(true, filters);
        Frame frame;
        auto *picture = frame.ptr;
        std::vector<uint8_t> bytes(width * height * 3 / 2);
        while (send(0, nullptr, 0)) {
            int status = av_buffersink_get_frame(graph.sink, picture);
            if (status == AVERROR(EAGAIN)) {
                av_usleep(1000);
                continue;
            }
            check(status, "Screen capture");
            if (picture->width != width || picture->height != height || picture->format != AV_PIX_FMT_YUV420P)
                throw std::runtime_error("Unexpected screen frame format");
            check(av_image_copy_to_buffer(bytes.data(), bytes.size(), picture->data, picture->linesize,
                                          AV_PIX_FMT_YUV420P, width, height, 1), "Screen capture pixels");
            av_frame_unref(picture);
            if (!send(1, bytes.data(), bytes.size())) break;
        }
    }, error, size);
}
