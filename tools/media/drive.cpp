#if defined(__linux__)

#include <fcntl.h>
#include <linux/cdrom.h>
#include <sys/ioctl.h>
#include <systemd/sd-bus.h>
#include <unistd.h>

#include <cstring>
#include <cstdio>

static bool eject(const char *device, sd_bus *bus) {
    const char *service = "org.freedesktop.UDisks2";
    char block[128];
    std::snprintf(block, sizeof block, "/org/freedesktop/UDisks2/block_devices/%s", device + 5);
    sd_bus_message *reply = nullptr;
    if (sd_bus_get_property(bus, service, block, "org.freedesktop.UDisks2.Block", "Drive",
                            nullptr, &reply, "o") < 0) return false;
    const char *drive = nullptr;
    bool ejected = false;
    if (sd_bus_message_read(reply, "o", &drive) > 0) {
        sd_bus_call_method(bus, service, block, "org.freedesktop.UDisks2.Filesystem", "Unmount",
                           nullptr, nullptr, "a{sv}", 0);
        ejected = sd_bus_call_method(bus, service, drive, "org.freedesktop.UDisks2.Drive", "Eject",
                                     nullptr, nullptr, "a{sv}", 0) >= 0;
    }
    sd_bus_message_unref(reply);
    return ejected;
}

extern "C" __attribute__((visibility("default"))) void cms_eject(const char *device) {
    if (std::strncmp(device, "/dev/sr", 7) || !device[7] || device[7 + std::strspn(device + 7, "0123456789")]) return;
    sd_bus *bus = nullptr;
    if (sd_bus_open_system(&bus) >= 0) {
        bool ejected = eject(device, bus);
        sd_bus_flush_close_unref(bus);
        if (ejected) return;
    }
    int fd = open(device, O_RDONLY | O_NONBLOCK | O_CLOEXEC | O_NOFOLLOW);
    if (fd >= 0) {
        ioctl(fd, CDROMEJECT);
        close(fd);
    }
}

#elif defined(__APPLE__)

#include <DiskArbitration/DiskArbitration.h>
#include <IOKit/IOKitLib.h>
#include <dispatch/dispatch.h>
#include <new>
#include <cstring>

struct Tray {
    DASessionRef session = DASessionCreate(kCFAllocatorDefault);
    DADiskRef drive = nullptr;

    ~Tray() {
        if (drive) CFRelease(drive);
        if (session) {
            DASessionSetDispatchQueue(session, nullptr);
            CFRelease(session);
        }
    }

    static void finished(DADiskRef, DADissenterRef, void *context) {
        delete static_cast<Tray *>(context);
    }

    static void unmounted(DADiskRef disk, DADissenterRef error, void *context) {
        if (error) finished(disk, error, context);
        else DADiskEject(disk, kDADiskEjectOptionDefault, finished, context);
    }
};

extern "C" __attribute__((visibility("default"))) void cms_eject(const char *path) {
    Tray *tray = new (std::nothrow) Tray;
    if (!tray) return;
    auto url = CFURLCreateFromFileSystemRepresentation(kCFAllocatorDefault, reinterpret_cast<const UInt8 *>(path),
                                                       std::strlen(path), true);
    auto disk = url && tray->session ? DADiskCreateFromVolumePath(kCFAllocatorDefault, tray->session, url) : nullptr;
    if (url) CFRelease(url);
    if (disk) {
        tray->drive = DADiskCopyWholeDisk(disk);
        CFRelease(disk);
    }
    auto media = tray->drive ? DADiskCopyIOMedia(tray->drive) : IO_OBJECT_NULL;
    bool optical = media && (IOObjectConformsTo(media, "IOCDMedia") || IOObjectConformsTo(media, "IODVDMedia") ||
                              IOObjectConformsTo(media, "IOBDMedia"));
    if (media) IOObjectRelease(media);
    if (!optical) {
        delete tray;
        return;
    }
    DASessionSetDispatchQueue(tray->session, dispatch_get_global_queue(QOS_CLASS_UTILITY, 0));
    DADiskUnmount(tray->drive, kDADiskUnmountOptionWhole, Tray::unmounted, tray);
}

#endif
