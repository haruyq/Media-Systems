#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <initguid.h>
#include <mmdeviceapi.h>
#include <audioclient.h>
#include <propsys.h>
#include <cwchar>
#include <cwctype>
#include <cstdio>
#include <cstdlib>

// MinGW lacks audioclientactivationparams.h.
enum AUDIOCLIENT_ACTIVATION_TYPE { AUDIOCLIENT_ACTIVATION_TYPE_DEFAULT = 0, AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK = 1 };
enum PROCESS_LOOPBACK_MODE {
    PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE = 0,
    PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE = 1
};
struct AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS { DWORD TargetProcessId; PROCESS_LOOPBACK_MODE ProcessLoopbackMode; };
struct AUDIOCLIENT_ACTIVATION_PARAMS {
    AUDIOCLIENT_ACTIVATION_TYPE ActivationType;
    union { AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS ProcessLoopbackParams; };
};
static const wchar_t VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK[] = L"VAD\\Process_Loopback";
DEFINE_PROPERTYKEY(PKEY_Device_FriendlyName_, 0xa45c254e, 0xdf1c, 0x4efd, 0x80, 0x20, 0x67, 0xd1, 0x46, 0xa8, 0x50, 0xe0, 14);

static const UINT32 kRate = 48000, kChannels = 2, kBits = 16, kFrameBytes = kChannels * kBits / 8;
static const REFERENCE_TIME kBuffer = 200000;

#include <memory>
#include <wrl/client.h>
#include "capture.h"

using Microsoft::WRL::ComPtr;

static WAVEFORMATEX pcmFormat() {
    WAVEFORMATEX f{};
    f.wFormatTag = WAVE_FORMAT_PCM;
    f.nChannels = kChannels;
    f.nSamplesPerSec = kRate;
    f.wBitsPerSample = kBits;
    f.nBlockAlign = kFrameBytes;
    f.nAvgBytesPerSec = kRate * kFrameBytes;
    return f;
}

static ComPtr<IMMDeviceEnumerator> enumerator() {
    ComPtr<IMMDeviceEnumerator> e;
    if (FAILED(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL, __uuidof(IMMDeviceEnumerator), (void **)&e)))
        fail("Cannot open the Windows audio device list");
    return e;
}

static int list(Output out) {
    ComPtr<IMMDeviceCollection> devices;
    if (FAILED(enumerator()->EnumAudioEndpoints(eCapture, DEVICE_STATE_ACTIVE, &devices)))
        fail("Cannot list capture devices");
    UINT count = 0;
    devices->GetCount(&count);
    for (UINT i = 0; i < count; i++) {
        ComPtr<IMMDevice> device;
        LPWSTR id = nullptr;
        if (FAILED(devices->Item(i, &device)) || FAILED(device->GetId(&id))) continue;
        PROPVARIANT name;
        PropVariantInit(&name);
        ComPtr<IPropertyStore> props;
        if (SUCCEEDED(device->OpenPropertyStore(STGM_READ, &props))) props->GetValue(PKEY_Device_FriendlyName_, &name);
        const wchar_t *friendly = name.vt == VT_LPWSTR ? name.pwszVal : L"";
        wchar_t line[2048];
        int len = swprintf(line, 2048, L"%ls\t%ls\n", id, friendly);
        if (len > 0) {
            char utf8[8192];
            int bytes = WideCharToMultiByte(CP_UTF8, 0, line, len, utf8, sizeof utf8, nullptr, nullptr);
            if (bytes > 0 && !out(utf8, bytes)) return 1;
        }
        PropVariantClear(&name);
        CoTaskMemFree(id);
    }
    return 0;
}

struct ActivateHandler : IActivateAudioInterfaceCompletionHandler, IAgileObject {
    HANDLE done = CreateEventW(nullptr, TRUE, FALSE, nullptr);
    // Activation calls back on an MTA worker thread, so the handler must be agile.
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void **out) override {
        if (riid == __uuidof(IUnknown) || riid == __uuidof(IActivateAudioInterfaceCompletionHandler))
            *out = static_cast<IActivateAudioInterfaceCompletionHandler *>(this);
        else if (riid == __uuidof(IAgileObject))
            *out = static_cast<IAgileObject *>(this);
        else {
            *out = nullptr;
            return E_NOINTERFACE;
        }
        AddRef();
        return S_OK;
    }

    LONG refs = 1;
    ~ActivateHandler() { if (done) CloseHandle(done); }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&refs); }
    ULONG STDMETHODCALLTYPE Release() override {
        LONG left = InterlockedDecrement(&refs);
        if (!left) delete this;
        return left;
    }
    HRESULT STDMETHODCALLTYPE ActivateCompleted(IActivateAudioInterfaceAsyncOperation *) override {
        SetEvent(done);
        return S_OK;
    }
};

static DWORD windowsBuild() {
    // GetVersionEx reports 6.2 to unmanifested programs.
    OSVERSIONINFOW v{sizeof v};
    auto rtlGetVersion = (LONG(WINAPI *)(OSVERSIONINFOW *))GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "RtlGetVersion");
    return rtlGetVersion && rtlGetVersion(&v) == 0 ? v.dwBuildNumber : 0;
}

static ComPtr<IAudioClient> processLoopback(DWORD pid, PROCESS_LOOPBACK_MODE mode) {
    if (windowsBuild() < 20348) fail("Process loopback needs Windows 10 build 20348 or later");
    HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    // Access denied still means the process exists.
    if (!process && GetLastError() != ERROR_ACCESS_DENIED) fail("No such process");
    DWORD exitCode = 0;
    bool exited = process && GetExitCodeProcess(process, &exitCode) && exitCode != STILL_ACTIVE;
    if (process) CloseHandle(process);
    if (exited) fail("No such process");

    AUDIOCLIENT_ACTIVATION_PARAMS params{};
    params.ActivationType = AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK;
    params.ProcessLoopbackParams = {pid, mode};
    PROPVARIANT var;
    PropVariantInit(&var);
    var.vt = VT_BLOB;
    var.blob.cbSize = sizeof params;
    var.blob.pBlobData = reinterpret_cast<BYTE *>(&params);

    ComPtr<ActivateHandler> handler;
    handler.Attach(new ActivateHandler());
    ComPtr<IActivateAudioInterfaceAsyncOperation> op;
    if (FAILED(ActivateAudioInterfaceAsync(VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK, __uuidof(IAudioClient), &var, handler.Get(), &op)))
        fail("Cannot start process loopback capture");
    if (WaitForSingleObject(handler->done, 5000) != WAIT_OBJECT_0) fail("Process loopback activation timed out");
    HRESULT hr = E_FAIL;
    ComPtr<IUnknown> unknown;
    if (FAILED(op->GetActivateResult(&hr, &unknown)) || FAILED(hr) || !unknown) fail("Cannot start process loopback capture");
    ComPtr<IAudioClient> client;
    unknown->QueryInterface(__uuidof(IAudioClient), (void **)&client);
    WAVEFORMATEX format = pcmFormat();
    // Process loopback has no mix format; it converts to whatever format is asked for here.
    if (!client || FAILED(client->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_EVENTCALLBACK,
                                             kBuffer, 0, &format, nullptr)))
        fail("Cannot start process loopback capture");
    return client;
}

static ComPtr<IAudioClient> captureDevice(const wchar_t *id) {
    ComPtr<IMMDevice> device;
    if (FAILED(enumerator()->GetDevice(id, &device))) fail("No such capture device");
    ComPtr<IMMEndpoint> endpoint;
    EDataFlow flow = eRender;
    if (FAILED(device->QueryInterface(__uuidof(IMMEndpoint), (void **)&endpoint)) || FAILED(endpoint->GetDataFlow(&flow)) || flow != eCapture)
        fail("No such capture device");
    DWORD state = 0;
    if (FAILED(device->GetState(&state)) || state != DEVICE_STATE_ACTIVE) fail("Capture device is not active");
    ComPtr<IAudioClient> client;
    if (FAILED(device->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void **)&client))) fail("Cannot open capture device");
    WAVEFORMATEX format = pcmFormat();
    if (FAILED(client->Initialize(AUDCLNT_SHAREMODE_SHARED,
                                  AUDCLNT_STREAMFLAGS_EVENTCALLBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY,
                                  kBuffer, 0, &format, nullptr)))
        fail("Cannot open capture device");
    return client;
}

static int capture(ComPtr<IAudioClient> client, Output out) {
    HANDLE ready = CreateEventW(nullptr, FALSE, FALSE, nullptr);
    std::unique_ptr<void, decltype(&CloseHandle)> event(ready, CloseHandle);
    ComPtr<IAudioCaptureClient> capture;
    if (FAILED(client->SetEventHandle(ready)) || FAILED(client->GetService(__uuidof(IAudioCaptureClient), (void **)&capture)) ||
        FAILED(client->Start()))
        fail("Cannot start audio capture");
    static const char zeros[kRate * kFrameBytes]{}; // one second of silence
    while (out(nullptr, 0)) {
        if (WaitForSingleObject(ready, 50) == WAIT_TIMEOUT) continue;
        for (;;) {
            BYTE *data;
            UINT32 frames;
            DWORD flags;
            HRESULT hr = capture->GetBuffer(&data, &frames, &flags, nullptr, nullptr);
            if (hr == AUDCLNT_S_BUFFER_EMPTY) break;
            if (hr == AUDCLNT_E_DEVICE_INVALIDATED) fail("The capture device was removed");
            if (FAILED(hr)) fail("Audio capture failed");
            DWORD bytes = frames * kFrameBytes;
            bool ok = true;
            if (flags & AUDCLNT_BUFFERFLAGS_SILENT) {
                for (DWORD left = bytes; ok && left;) {
                    DWORD n = left < sizeof zeros ? left : sizeof zeros;
                    ok = out(zeros, n);
                    left -= n;
                }
            } else {
                ok = out(data, bytes);
            }
            capture->ReleaseBuffer(frames);
            if (!ok) return 0;
        }
    }
    client->Stop();
    return 0;
}

static DWORD parsePid(const wchar_t *s) {
    wchar_t *end;
    unsigned long pid = wcstoul(s, &end, 10);
    if (!*s || *end || !iswdigit(*s)) fail("The process id must be a number");
    return pid;
}

static int run(const char *mode, const char *target, Output out) {
    HRESULT hr = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    if (FAILED(hr) && hr != RPC_E_CHANGED_MODE) fail("Cannot initialize COM");
    struct Apartment {
        bool initialized;
        ~Apartment() { if (initialized) CoUninitialize(); }
    } apartment{SUCCEEDED(hr)};

    if (!strcmp(mode, "list")) return list(out);
    wchar_t id[2048];
    if (!MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, target, -1, id, 2048)) fail("Invalid device ID");
    if (!strcmp(mode, "device")) return capture(captureDevice(id), out);
    if (!strcmp(mode, "include")) return capture(processLoopback(parsePid(id), PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE), out);
    if (!strcmp(mode, "exclude")) return capture(processLoopback(parsePid(id), PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE), out);
    fail("Unknown capture mode");
}
