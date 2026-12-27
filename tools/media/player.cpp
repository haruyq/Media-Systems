extern "C" {
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavformat/avformat.h>
#include <libavutil/avstring.h>
#include <libavutil/display.h>
#include <libavutil/hwcontext.h>
#include <libavutil/opt.h>
#include <libavutil/time.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
}

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

#ifdef _WIN32
#define EXPORT extern "C" __declspec(dllexport)
#else
#define EXPORT extern "C" __attribute__((visibility("default")))
#endif

namespace {

using std::string;
constexpr AVRational micros{1, AV_TIME_BASE};
constexpr AVRational samples{1, 48000};

void check(int status) {
    if (status < 0) throw std::runtime_error("Playback failed");
}

template<class T>
T *require(T *value) {
    if (!value) throw std::bad_alloc();
    return value;
}

struct Options {
    AVDictionary *values = nullptr;
    ~Options() { av_dict_free(&values); }
    void set(const char *key, const char *value) {
        if (value && *value) check(av_dict_set(&values, key, value, 0));
    }
};

struct Interrupt {
    std::atomic_bool cancelled{false};
    std::atomic<int64_t> deadline{0};

    void begin() { deadline = av_gettime_relative() + 30000000; }

    static int stop(void *user) {
        auto &state = *static_cast<Interrupt *>(user);
        return state.cancelled || av_gettime_relative() >= state.deadline;
    }
};

struct Input {
    AVFormatContext *ctx = nullptr;
    AVPacket *packet = require(av_packet_alloc());
    bool eof = false;
    int64_t origin = AV_NOPTS_VALUE;
    int64_t stamp = 0;
    const char *initial = nullptr;
    string userAgent, referrer;
    bool remote = false;

    ~Input() {
        av_packet_free(&packet);
        avformat_close_input(&ctx);
    }

    // Only the initial cache/clip file can be local. A playlist cannot grant access to other files.
    static int openUrl(AVFormatContext *s, AVIOContext **pb, const char *url, int flags, AVDictionary **options) {
        auto &in = *static_cast<Input *>(s->opaque);
        if (flags & AVIO_FLAG_WRITE) return AVERROR(EACCES);
        if (in.initial && !strcmp(url, in.initial)) {
            in.initial = nullptr;
        } else {
            if (!in.remote) return AVERROR(EACCES);
            const char *nested = url;
            av_strstart(url, "crypto+", &nested);
            if (!av_stristart(nested, "https://", nullptr) && !av_stristart(nested, "http://", nullptr))
                return AVERROR(EACCES);
        }
        AVDictionary *opts = options ? *options : nullptr;
        bool network = av_stristart(url, "http", nullptr) || av_strstart(url, "crypto+", nullptr);
        av_dict_set(&opts, "protocol_whitelist", network ? "http,https,tls,tcp,crypto" : "file", 0);
        if (network) {
            if (!in.userAgent.empty()) av_dict_set(&opts, "user_agent", in.userAgent.c_str(), 0);
            if (!in.referrer.empty()) av_dict_set(&opts, "referer", in.referrer.c_str(), 0);
            av_dict_set(&opts, "tls_verify", "1", 0);
        }
        int status = avio_open2(pb, url, flags, &s->interrupt_callback, &opts);
        if (options) *options = opts;
        else av_dict_free(&opts);
        return status;
    }

    void open(Interrupt &interrupt, const char *url, const char *agent, const char *referer, bool manifest,
              int bufferMillis) {
        ctx = require(avformat_alloc_context());
        ctx->interrupt_callback = {Interrupt::stop, &interrupt};
        ctx->opaque = this;
        ctx->io_open = openUrl;
        initial = url;
        if (agent) userAgent = agent;
        if (referer) referrer = referer;
        bool rtsp = av_stristart(url, "rtsp://", nullptr);
        bool web = av_stristart(url, "https://", nullptr) || av_stristart(url, "http://", nullptr);
        remote = web || manifest;
        Options options;
        options.set("protocol_whitelist", rtsp ? "rtp,tcp,udp" : web ? "https,http,tls,tcp,crypto"
                    : manifest ? "file,https,http,tls,tcp,crypto" : "file");
        options.set("format_whitelist", "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,asf,flv,live_flv,ogg,mp3,wav,"
                    "flac,aac,ac3,eac3,dts,mpegts,mpeg,mpegvideo,h264,hevc,vc1,mxf,hls,dash,rtsp,rtp,"
                    "mjpeg,mpjpeg,aiff,ape,wv,caf,amr,au,loas,ac4,tta,webvtt,srt,ass");
        options.set("user_agent", agent);
        options.set("referer", referer);
        options.set("rw_timeout", "15000000");
        if (web || manifest) {
            options.set("tls_verify", "1");
            options.set("extension_picky", "0");
            options.set("reconnect", "1");
            options.set("reconnect_on_network_error", "1");
            options.set("reconnect_delay_max", "3");
        }
        if (rtsp) {
            options.set("rtsp_transport", "tcp");
            options.set("timeout", "15000000");
            options.set("buffer_size", "4194304");
            options.set("max_delay", std::to_string(bufferMillis * 1000LL).c_str());
            options.set("analyzeduration", "1000000");
        }
        interrupt.begin();
        check(avformat_open_input(&ctx, url, nullptr, &options.values));
        initial = nullptr;
        interrupt.begin();
        check(avformat_find_stream_info(ctx, nullptr));
        origin = ctx->start_time;
        if (origin == AV_NOPTS_VALUE && ctx->duration > 0) origin = 0;
    }

    bool seekable() const {
        if (ctx->ctx_flags & AVFMTCTX_UNSEEKABLE) return false;
        return (ctx->pb && (ctx->pb->seekable & AVIO_SEEKABLE_NORMAL))
                || !strcmp(ctx->iformat->name, "hls") || !strcmp(ctx->iformat->name, "dash");
    }

    int bestVideo(int limit) {
        int best = -1;
        for (unsigned i = 0; i < ctx->nb_streams; ++i) {
            auto *stream = ctx->streams[i];
            auto *par = stream->codecpar;
            if (par->codec_type != AVMEDIA_TYPE_VIDEO || stream->disposition & AV_DISPOSITION_ATTACHED_PIC
                    || !avcodec_find_decoder(par->codec_id)) continue;
            if (best < 0) {
                best = i;
                continue;
            }
            auto *prev = ctx->streams[best]->codecpar;
            bool fits = !limit || par->height <= limit;
            if (fits != (!limit || prev->height <= limit)) {
                if (fits) best = i;
            } else if (par->height == prev->height ? par->bit_rate > prev->bit_rate
                       : fits ? par->height > prev->height : par->height < prev->height) {
                best = i;
            }
        }
        return best;
    }

    void select(int video, int audio) {
        for (unsigned i = 0; i < ctx->nb_streams; ++i) {
            auto *s = ctx->streams[i];
            s->discard = s->index == video || s->index == audio ? AVDISCARD_DEFAULT : AVDISCARD_ALL;
        }
    }

    void seek(Interrupt &interrupt, int64_t target) {
        interrupt.begin();
        av_packet_unref(packet);
        eof = false;
        if (!strcmp(ctx->iformat->name, "mpegts") || !strcmp(ctx->iformat->name, "mpeg"))
            target = std::max<int64_t>(0, target - 2000000);
        int64_t time = target + (origin == AV_NOPTS_VALUE ? 0 : origin);
        check(avformat_seek_file(ctx, -1, INT64_MIN, time, time, AVSEEK_FLAG_BACKWARD));
    }

    bool read(Interrupt &interrupt) {
        if (!ctx || eof) return false;
        if (packet->buf) return true;
        interrupt.begin();
        for (;;) {
            int result = av_read_frame(ctx, packet);
            if (result == AVERROR_EOF) {
                eof = true;
                return false;
            }
            if (result == AVERROR(EAGAIN) && !Interrupt::stop(&interrupt)) {
                av_usleep(2000);
                continue;
            }
            check(result);
            auto *stream = ctx->streams[packet->stream_index];
            if (stream->discard != AVDISCARD_ALL) {
                int64_t ts = packet->dts == AV_NOPTS_VALUE ? packet->pts : packet->dts;
                if (ts != AV_NOPTS_VALUE) {
                    stamp = av_rescale_q(ts, stream->time_base, micros);
                    if (origin == AV_NOPTS_VALUE) origin = stamp;
                    stamp -= origin;
                }
                return true;
            }
            av_packet_unref(packet);
        }
    }
};

struct Track {
    AVStream *stream = nullptr;
    Input *input = nullptr;
    AVCodecContext *codec = nullptr;
    AVFrame *decoded = require(av_frame_alloc());
    AVFrame *cpu = require(av_frame_alloc());
    AVPixelFormat acceleration = AV_PIX_FMT_NONE;
    int64_t next = 0;
    bool drained = false;

    ~Track() {
        av_frame_free(&decoded);
        av_frame_free(&cpu);
        avcodec_free_context(&codec);
    }

    static AVPixelFormat format(AVCodecContext *ctx, const AVPixelFormat *formats) {
        auto *track = static_cast<Track *>(ctx->opaque);
        for (auto *f = formats; *f != AV_PIX_FMT_NONE; ++f)
            if (*f == track->acceleration) return *f;
        return avcodec_default_get_format(ctx, formats);
    }

    void hardware(const AVCodec *decoder) {
#ifdef _WIN32
        constexpr AVHWDeviceType types[] = {AV_HWDEVICE_TYPE_D3D11VA, AV_HWDEVICE_TYPE_DXVA2};
#elif defined(__APPLE__)
        constexpr AVHWDeviceType types[] = {AV_HWDEVICE_TYPE_VIDEOTOOLBOX};
#else
        constexpr AVHWDeviceType types[] = {AV_HWDEVICE_TYPE_VAAPI, AV_HWDEVICE_TYPE_CUDA};
#endif
        for (auto type : types) {
            for (int i = 0; ; ++i) {
                auto *config = avcodec_get_hw_config(decoder, i);
                if (!config) break;
                if (config->device_type != type || !(config->methods & AV_CODEC_HW_CONFIG_METHOD_HW_DEVICE_CTX)) continue;
                if (av_hwdevice_ctx_create(&codec->hw_device_ctx, type, nullptr, nullptr, 0) < 0) break;
                acceleration = config->pix_fmt;
                codec->opaque = this;
                codec->get_format = format;
                return;
            }
        }
    }

    void open(Input &in, int index, bool scan) {
        input = &in;
        stream = in.ctx->streams[index];
        auto id = stream->codecpar->codec_id;
        auto *decoder = id == AV_CODEC_ID_AV1 ? avcodec_find_decoder_by_name("libdav1d") : avcodec_find_decoder(id);
        codec = require(avcodec_alloc_context3(require(decoder)));
        check(avcodec_parameters_to_context(codec, stream->codecpar));
        codec->pkt_timebase = stream->time_base;
        codec->thread_count = scan ? 1 : 4;
        codec->max_pixels = 8192LL * 4320;
        codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
        if (!scan && codec->codec_type == AVMEDIA_TYPE_VIDEO) hardware(decoder);
        int status = avcodec_open2(codec, decoder, nullptr);
        if (status < 0 && acceleration != AV_PIX_FMT_NONE) {
            avcodec_free_context(&codec);
            acceleration = AV_PIX_FMT_NONE;
            open(in, index, true);
        } else check(status);
    }

    void reset(int64_t position) {
        if (codec) avcodec_flush_buffers(codec);
        next = position;
        drained = false;
    }

    AVFrame *receive(int64_t &time) {
        av_frame_unref(decoded);
        int status = avcodec_receive_frame(codec, decoded);
        if (status == AVERROR_EOF || status == AVERROR(EAGAIN)) return nullptr;
        check(status);
        time = decoded->best_effort_timestamp == AV_NOPTS_VALUE || input->origin == AV_NOPTS_VALUE ? next
                : av_rescale_q(decoded->best_effort_timestamp, stream->time_base, micros) - input->origin;
        if (decoded->nb_samples) next = time + av_rescale(decoded->nb_samples, AV_TIME_BASE, decoded->sample_rate);
        else next = time + (decoded->duration > 0 ? av_rescale_q(decoded->duration, stream->time_base, micros)
                                                : stream->avg_frame_rate.num > 0
                                                  ? av_rescale_q(1, av_inv_q(stream->avg_frame_rate), micros) : 40000);
        if (decoded->format != acceleration || decoded->nb_samples) return decoded;
        av_frame_unref(cpu);
        check(av_hwframe_transfer_data(cpu, decoded, 0));
        check(av_frame_copy_props(cpu, decoded));
        return cpu;
    }
};

struct Pictures {
    AVFilterGraph *graph = nullptr;
    AVFilterContext *source = nullptr, *sink = nullptr;
    AVFrame *filtered = require(av_frame_alloc());
    int width = 0, height = 0, format = -1;
    std::vector<string> subtitles;
    int rotation = 0;
    SwsContext *scale = nullptr;
    std::vector<uint8_t> pixels;

    ~Pictures() {
        avfilter_graph_free(&graph);
        av_frame_free(&filtered);
        sws_freeContext(scale);
    }

    AVFilterContext *append(AVFilterContext *previous, const char *name, const char *args = nullptr) {
        AVFilterContext *filter = nullptr;
        check(avfilter_graph_create_filter(&filter, require(avfilter_get_by_name(name)), nullptr, args, nullptr, graph));
        if (previous) check(avfilter_link(previous, 0, filter, 0));
        return filter;
    }

    static bool captionFile(const char *path) {
        AVIOContext *io = nullptr;
        if (avio_open(&io, path, AVIO_FLAG_READ) < 0) return false;
        const AVInputFormat *type = nullptr;
        int result = av_probe_input_buffer2(io, &type, path, nullptr, 0, 0);
        avio_closep(&io);
        return result >= 0 && type && av_match_name(type->name, "ass,srt,webvtt");
    }

    void configure(AVFrame *frame) {
        avfilter_graph_free(&graph);
        graph = require(avfilter_graph_alloc());
        graph->nb_threads = 1;
        width = frame->width;
        height = frame->height;
        format = frame->format;
        char args[180];
        std::snprintf(args, sizeof args, "video_size=%dx%d:pix_fmt=%d:time_base=1/1000000:pixel_aspect=1/1",
                      width, height, format);
        source = append(nullptr, "buffer", args);
        auto *last = source;
        if (rotation == 1 || rotation == 3) last = append(last, "transpose", rotation == 1 ? "clock" : "cclock");
        if (rotation == 2) last = append(append(last, "hflip"), "vflip");
        if (!subtitles.empty()) {
            auto *filter = require(avfilter_graph_alloc_filter(graph, require(avfilter_get_by_name("subtitles")), "captions"));
            check(av_opt_set(filter, "filename", subtitles.front().c_str(), AV_OPT_SEARCH_CHILDREN));
            if (avfilter_init_str(filter, nullptr) < 0) {
                subtitles.erase(subtitles.begin());
                configure(frame);
                return;
            }
            check(avfilter_link(last, 0, filter, 0));
            last = filter;
        }
        sink = append(last, "buffersink");
        check(avfilter_graph_config(graph, nullptr));
    }

    AVFrame *picture(AVFrame *frame, int64_t time) {
        if (subtitles.empty() && !rotation) return require(av_frame_clone(frame));
        if (!graph || width != frame->width || height != frame->height || format != frame->format) configure(frame);
        frame->pts = time;
        check(av_buffersrc_add_frame_flags(source, frame, AV_BUFFERSRC_FLAG_KEEP_REF));
        av_frame_unref(filtered);
        check(av_buffersink_get_frame(sink, filtered));
        return require(av_frame_clone(filtered));
    }

    // Called only by the presenter, after late pictures have been discarded.
    const uint8_t *draw(AVFrame *frame, int w, int h) {
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || (int64_t) w * h > 8192LL * 4320) return nullptr;
        scale = sws_getCachedContext(scale, frame->width, frame->height, (AVPixelFormat) frame->format,
                                     w, h, AV_PIX_FMT_RGBA, SWS_BILINEAR, nullptr, nullptr, nullptr);
        require(scale);
        const int *matrix = sws_getCoefficients(frame->colorspace == AVCOL_SPC_UNSPECIFIED
                                                ? (frame->height >= 720 ? SWS_CS_ITU709 : SWS_CS_DEFAULT)
                                                : frame->colorspace);
        sws_setColorspaceDetails(scale, matrix, frame->color_range == AVCOL_RANGE_JPEG, matrix, 1, 0, 1 << 16, 1 << 16);
        pixels.resize((size_t) w * h * 4 + AV_INPUT_BUFFER_PADDING_SIZE);
        uint8_t *planes[4] = {pixels.data()};
        int stride[4] = {w * 4};
        check(sws_scale(scale, frame->data, frame->linesize, 0, frame->height, planes, stride));
        return pixels.data();
    }
};

struct Sound {
    SwrContext *swr = nullptr;
    AVChannelLayout layout{};
    int rate = 0, format = -1;
    std::vector<uint8_t> bytes;
    int64_t next = 0;

    ~Sound() { reset(); }

    void reset() {
        swr_free(&swr);
        av_channel_layout_uninit(&layout);
    }

    int convert(AVFrame *frame, int64_t &time) {
        if (!frame && !swr) return 0;
        if (frame && (!swr || rate != frame->sample_rate || format != frame->format
                      || av_channel_layout_compare(&frame->ch_layout, &layout))) {
            reset();
            rate = frame->sample_rate;
            format = frame->format;
            if (rate <= 0 || rate > 768000) throw std::runtime_error("Invalid rate");
            check(av_channel_layout_copy(&layout, &frame->ch_layout));
            AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
            check(swr_alloc_set_opts2(&swr, &stereo, AV_SAMPLE_FMT_S16, 48000, &layout,
                                      (AVSampleFormat) format, rate, 0, nullptr));
            check(swr_init(swr));
        }
        time = frame ? time - swr_get_delay(swr, AV_TIME_BASE) : next;
        int count = frame ? frame->nb_samples : 0;
        int capacity = swr_get_out_samples(swr, count);
        check(capacity);
        if (capacity > 480000) throw std::runtime_error("Invalid audio block");
        bytes.resize((size_t) capacity * 4);
        auto *out = bytes.data();
        int n = swr_convert(swr, &out, capacity, frame ? (const uint8_t **) frame->extended_data : nullptr, count);
        check(n);
        next = time + av_rescale_q(n, samples, micros);
        return n;
    }
};

struct Player {
    Interrupt interrupt;
    Input main, extra;
    Track video, audio;
    Track *current = nullptr;
    Pictures pictures;
    Sound sound;
    int64_t target = 0;

    int open(const char *url, const char *second, const char *const *captions, const char *agent, const char *referer,
             int limit, int flags, int bufferMillis, int64_t *duration) {
        bool scan = flags & 2;
        main.open(interrupt, url, agent, referer, flags & 4, bufferMillis);
        int v = flags & 1 ? main.bestVideo(limit) : -1;
        if (second && *second) extra.open(interrupt, second, agent, referer, false, bufferMillis);
        auto &a = extra.ctx ? extra : main;
        int index = av_find_best_stream(a.ctx, AVMEDIA_TYPE_AUDIO, -1, extra.ctx ? -1 : v, nullptr, 0);
        if ((v < 0 || extra.ctx) && index < 0) throw std::runtime_error("No playable stream");
        main.select(v, extra.ctx ? -1 : index);
        if (extra.ctx) extra.select(-1, index);
        if (v >= 0) {
            video.open(main, v, scan);
            for (int i = 0; captions && i < 8 && captions[i]; ++i)
                if (Pictures::captionFile(captions[i])) pictures.subtitles.emplace_back(captions[i]);
            auto *par = video.stream->codecpar;
            auto *side = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX);
            if (side && side->size >= 9 * sizeof(int32_t)) {
                double angle = av_display_rotation_get((int32_t *) side->data);
                if (std::isfinite(angle)) pictures.rotation = ((int) std::lround(-angle / 90) % 4 + 4) % 4;
            }
        }
        if (index >= 0) audio.open(a, index, scan);
        *duration = std::max<int64_t>(0, main.ctx->duration);
        return (main.seekable() && a.seekable() ? 1 : 0) | (v >= 0 ? 2 : 0) | (index >= 0 ? 4 : 0);
    }

    void seek(int64_t position) {
        main.seek(interrupt, position);
        if (extra.ctx) extra.seek(interrupt, position);
        audio.reset(position);
        video.reset(position);
        sound.reset();
        current = nullptr;
        target = position;
    }

    bool feed() {
        bool primary = main.read(interrupt);
        bool secondary = extra.read(interrupt);
        if (primary || secondary) {
            Input &in = !secondary || (primary && main.stamp <= extra.stamp) ? main : extra;
            auto *pkt = in.packet;
            current = in.ctx->streams[pkt->stream_index] == video.stream ? &video : &audio;
            int status = avcodec_send_packet(current->codec, pkt);
            av_packet_unref(pkt);
            if (status != AVERROR_INVALIDDATA) check(status);
            return true;
        }
        for (Track *t : {&audio, &video}) {
            if (t->codec && !t->drained) {
                t->drained = true;
                current = t;
                check(avcodec_send_packet(t->codec, nullptr));
                return true;
            }
        }
        return false;
    }

    int read(int64_t *info, void **data) {
        while (!interrupt.cancelled) {
            int64_t time = 0;
            AVFrame *frame = nullptr;
            if (current) {
                frame = current->receive(time);
                if (!frame) current = nullptr;
            }
            if (!current && feed()) continue;
            if (current == &video) {
                if (time < target) continue;
                auto *copy = pictures.picture(frame, time);
                *data = copy;
                info[0] = time;
                info[1] = copy->width;
                info[2] = copy->height;
                return 2;
            }
            int count = sound.convert(frame, time);
            if (!count && !current) return 0;
            if (!count || sound.next <= target) continue;
            int trim = time < target ? (int) av_rescale_q(target - time, micros, samples) : 0;
            if (trim >= count) continue;
            info[0] = time + av_rescale_q(trim, samples, micros);
            info[1] = count - trim;
            *data = sound.bytes.data() + trim * 4;
            return 1;
        }
        return 0;
    }
};

}

EXPORT Player *cms_player_create() {
    try {
        // FFmpeg diagnostics can include signed URLs and request headers.
        static const bool quiet = (av_log_set_level(AV_LOG_QUIET), true);
        (void) quiet;
        return new Player();
    } catch (...) { return nullptr; }
}

EXPORT int cms_player_open(Player *p, const char *url, const char *second, const char *const *captions,
                           const char *agent, const char *referer, int height, int flags, int buffer, int64_t *duration) {
    try { return p->open(url, second, captions, agent, referer, height, flags, buffer, duration); }
    catch (...) { return -1; }
}

EXPORT int cms_player_seek(Player *p, int64_t micros) {
    try { p->seek(micros); return 0; }
    catch (...) { return -1; }
}

EXPORT int cms_player_next(Player *p, int64_t *info, void **data) {
    try { return p->read(info, data); }
    catch (...) { return -1; }
}

EXPORT const uint8_t *cms_player_draw(Player *p, AVFrame *frame, int width, int height) {
    try { return p->pictures.draw(frame, width, height); }
    catch (...) { return nullptr; }
}

EXPORT void cms_player_drop(AVFrame *frame) { av_frame_free(&frame); }
EXPORT void cms_player_cancel(Player *p) { p->interrupt.cancelled = true; }
EXPORT void cms_player_release(Player *p) { delete p; }
