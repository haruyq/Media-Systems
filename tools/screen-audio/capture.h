#pragma once

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <stdexcept>

#ifdef _WIN32
#define EXPORT extern "C" __declspec(dllexport)
#else
#define EXPORT extern "C" __attribute__((visibility("default")))
#endif

using Output = int (*)(const void *, int);

[[noreturn]] static void fail(const char *message) {
    throw std::runtime_error(message);
}

static int run(const char *mode, const char *target, Output out);

EXPORT int cms_audio(const char *mode, const char *target, Output out, char *error, int size) {
    try {
        return run(mode, target, out);
    } catch (const std::exception &e) {
        std::snprintf(error, size, "%s", e.what());
    } catch (...) {
        std::snprintf(error, size, "Audio capture failed");
    }
    return -1;
}
