#include <pulse/pulseaudio.h>

#include <algorithm>
#include "capture.h"
#include <chrono>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <xcb/xcb.h>
#include <errno.h>
#include <fstream>
#include <map>
#include <string>
#include <thread>
#include <unistd.h>
#include <vector>

namespace {

constexpr uint32_t kRate = 48000;
constexpr uint8_t kChannels = 2;
constexpr size_t kFrameBytes = kChannels * 2;
constexpr size_t kChunkFrames = 480; // 10 ms
constexpr size_t kChunkBytes = kChunkFrames * kFrameBytes;
constexpr size_t kMaxBufferBytes = kChunkBytes * 6; // 60 ms drift cap

pid_t parentPid(pid_t pid) {
    std::ifstream in("/proc/" + std::to_string(pid) + "/stat");
    if (!in) return 0;
    std::string line;
    std::getline(in, line);
    size_t rparen = line.rfind(')');
    if (rparen == std::string::npos || rparen + 2 >= line.size()) return 0;
    const char *rest = line.c_str() + rparen + 2;
    char state = 0;
    long ppid = 0;
    if (std::sscanf(rest, "%c %ld", &state, &ppid) == 2 && ppid > 0) {
        return static_cast<pid_t>(ppid);
    }
    return 0;
}

bool isInProcessTree(pid_t candidate, pid_t root) {
    if (candidate <= 0 || root <= 0) return false;
    pid_t cur = candidate;
    for (int depth = 0; depth < 64 && cur > 1; ++depth) {
        if (cur == root) return true;
        pid_t ppid = parentPid(cur);
        if (ppid <= 0 || ppid == cur) break;
        cur = ppid;
    }
    return cur == root;
}

struct MonitorStream {
    uint32_t index = 0;
    pa_stream *stream = nullptr;
    std::deque<uint8_t> pcm;
};

struct Session {
    pa_mainloop *loop = pa_mainloop_new();
    pa_context *context = nullptr;
    std::map<uint32_t, MonitorStream> streams;
    pid_t target = 0;
    bool include = false;
    bool listed = false;
    Output out;

    explicit Session(Output out) : out(out) {}

    ~Session() {
        while (!streams.empty()) detach(streams.begin()->first);
        if (context) {
            pa_context_disconnect(context);
            pa_context_unref(context);
        }
        if (loop) pa_mainloop_free(loop);
    }

    void tick() {
        if (pa_mainloop_iterate(loop, 0, nullptr) < 0 || !PA_CONTEXT_IS_GOOD(pa_context_get_state(context)))
            fail("PulseAudio/PipeWire disconnected");
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }

    void connect() {
        if (!loop || !(context = pa_context_new(pa_mainloop_get_api(loop), "Media Systems")) ||
            pa_context_connect(context, nullptr, PA_CONTEXT_NOAUTOSPAWN, nullptr) < 0)
            fail("Cannot connect to PulseAudio/PipeWire");
        auto until = std::chrono::steady_clock::now() + std::chrono::seconds(5);
        while (pa_context_get_state(context) != PA_CONTEXT_READY) {
            if (std::chrono::steady_clock::now() > until) fail("PulseAudio connection timed out");
            tick();
        }
    }

    static void source(pa_context *, const pa_source_info *info, int eol, void *user) {
        auto &session = *static_cast<Session *>(user);
        if (eol) session.listed = true;
        if (!info || info->monitor_of_sink != PA_INVALID_INDEX || !info->name) return;
        std::string line = std::string(info->name) + "\t" + (info->description ? info->description : info->name) + "\n";
        session.out(line.data(), line.size());
    }

    void detach(uint32_t idx) {
        auto it = streams.find(idx);
        if (it == streams.end()) return;
        auto *stream = it->second.stream;
        pa_stream_disconnect(stream);
        pa_stream_unref(stream);
        streams.erase(it);
    }

    void attach(uint32_t index, const char *name) {
        if (streams.count(index)) return;
        pa_sample_spec spec{PA_SAMPLE_S16LE, kRate, kChannels};
        pa_buffer_attr attr{};
        attr.maxlength = UINT32_MAX;
        attr.fragsize = kChunkBytes;
        pa_stream *stream = pa_stream_new(context, "Media Systems capture", &spec, nullptr);
        if (!stream) return;
        if ((!name && pa_stream_set_monitor_stream(stream, index) < 0) ||
            pa_stream_connect_record(stream, name, &attr, PA_STREAM_ADJUST_LATENCY) < 0) {
            pa_stream_unref(stream);
            return;
        }
        streams.emplace(index, MonitorStream{index, stream, {}});
    }

    static void sink(pa_context *, const pa_sink_input_info *info, int, void *user) {
        if (!info || !info->proplist) return;
        auto &session = *static_cast<Session *>(user);
        const char *id = pa_proplist_gets(info->proplist, PA_PROP_APPLICATION_PROCESS_ID);
        pid_t pid = id ? std::atoi(id) : 0;
        if (pid != getpid() && isInProcessTree(pid, session.target) == session.include)
            session.attach(info->index, nullptr);
        else
            session.detach(info->index);
    }

    static void changed(pa_context *ctx, pa_subscription_event_type_t type, uint32_t idx, void *user) {
        if ((type & PA_SUBSCRIPTION_EVENT_FACILITY_MASK) != PA_SUBSCRIPTION_EVENT_SINK_INPUT) return;
        if ((type & PA_SUBSCRIPTION_EVENT_TYPE_MASK) == PA_SUBSCRIPTION_EVENT_REMOVE)
            static_cast<Session *>(user)->detach(idx);
        else if (auto *op = pa_context_get_sink_input_info(ctx, idx, sink, user))
            pa_operation_unref(op);
    }

    void capture() {
        auto next = std::chrono::steady_clock::now();
        while (out(nullptr, 0)) {
            tick();
            if (std::chrono::steady_clock::now() < next) continue;
            next = std::max(next + std::chrono::milliseconds(10), std::chrono::steady_clock::now());
            int32_t sum[kChunkFrames * kChannels]{};
            for (auto &[idx, ms] : streams) {
                if (!PA_STREAM_IS_GOOD(pa_stream_get_state(ms.stream))) {
                    if (!target) fail("Capture device stopped");
                    continue;
                }
                if (pa_stream_get_state(ms.stream) != PA_STREAM_READY) continue;
                while (pa_stream_readable_size(ms.stream)) {
                    const void *data = nullptr;
                    size_t bytes = 0;
                    if (pa_stream_peek(ms.stream, &data, &bytes) < 0 || !bytes) break;
                    auto *p = static_cast<const uint8_t *>(data);
                    if (p) ms.pcm.insert(ms.pcm.end(), p, p + bytes);
                    else ms.pcm.insert(ms.pcm.end(), bytes, 0);
                    if (ms.pcm.size() > kMaxBufferBytes)
                        ms.pcm.erase(ms.pcm.begin(), ms.pcm.end() - kMaxBufferBytes);
                    if (pa_stream_drop(ms.stream) < 0) break;
                }
                if (ms.pcm.size() < kChunkBytes) continue;
                for (size_t i = 0; i < std::size(sum); ++i)
                    sum[i] += static_cast<int16_t>(ms.pcm[i * 2] | (ms.pcm[i * 2 + 1] << 8));
                ms.pcm.erase(ms.pcm.begin(), ms.pcm.begin() + kChunkBytes);
            }
            int16_t pcm[kChunkFrames * kChannels];
            for (size_t i = 0; i < std::size(sum); ++i) pcm[i] = std::clamp(sum[i], -32768, 32767);
            if (!out(pcm, sizeof pcm)) return;
        }
    }
};

int windowPid(uint32_t window) {
    auto *connection = xcb_connect(nullptr, nullptr);
    if (!connection) return 0;
    int pid = 0;
    auto atom = xcb_intern_atom(connection, 1, 11, "_NET_WM_PID");
    if (auto *result = xcb_intern_atom_reply(connection, atom, nullptr)) {
        auto prop = xcb_get_property(connection, 0, window, result->atom, XCB_ATOM_CARDINAL, 0, 1);
        if (auto *reply = xcb_get_property_reply(connection, prop, nullptr)) {
            if (reply->format == 32 && xcb_get_property_value_length(reply) == 4)
                std::memcpy(&pid, xcb_get_property_value(reply), 4);
            std::free(reply);
        }
        std::free(result);
    }
    xcb_disconnect(connection);
    return pid;
}

} // namespace

static int run(const char *mode, const char *target, Output out) {
    if (!strcmp(mode, "window-pid")) return windowPid(std::strtoul(target, nullptr, 10));
    Session session(out);
    session.connect();
    auto *ctx = session.context;
    if (!strcmp(mode, "list")) {
        if (auto *op = pa_context_get_source_info_list(ctx, Session::source, &session)) {
            pa_operation_unref(op);
            auto until = std::chrono::steady_clock::now() + std::chrono::seconds(5);
            while (!session.listed && std::chrono::steady_clock::now() < until) session.tick();
        }
        return 0;
    }
    if (!strcmp(mode, "device")) {
        session.attach(PA_INVALID_INDEX, target);
        if (session.streams.empty()) fail("Cannot open capture device");
    } else {
        session.target = std::atoi(target);
        if (session.target <= 0 || (kill(session.target, 0) && errno == ESRCH)) fail("No such process");
        session.include = !strcmp(mode, "include");
        pa_context_set_subscribe_callback(ctx, Session::changed, &session);
        if (auto *op = pa_context_subscribe(ctx, PA_SUBSCRIPTION_MASK_SINK_INPUT, nullptr, nullptr)) pa_operation_unref(op);
        if (auto *op = pa_context_get_sink_input_info_list(ctx, Session::sink, &session)) pa_operation_unref(op);
    }
    session.capture();
    return 0;
}
