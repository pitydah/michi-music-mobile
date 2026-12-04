#pragma once
// Linux USBDEVFS UAPI. The NDK sysroot may not expose linux/usbdevice_fs.h;
// these declarations mirror the stable ioctl ABI fields used here.
#include <sys/ioctl.h>
#if defined(__has_include) && __has_include(<linux/usbdevice_fs.h>) && !defined(WAVE2_FORCE_USBFS_UAPI)
#include <linux/usbdevice_fs.h>
#else
struct usbdevfs_iso_packet_desc { unsigned int length; unsigned int actual_length; unsigned int status; };
struct usbdevfs_urb {
    unsigned char type;
    unsigned char endpoint;
    int status;
    unsigned int flags;
    void* buffer;
    int buffer_length;
    int actual_length;
    int start_frame;
    union { int number_of_packets; unsigned int stream_id; };
    int error_count;
    unsigned int signr;
    void* usercontext;
    struct usbdevfs_iso_packet_desc iso_frame_desc[];
};
#define USBDEVFS_URB_TYPE_ISO 0
#define USBDEVFS_URB_ISO_ASAP 0x02
#define USBDEVFS_SUBMITURB _IOR('U', 10, struct usbdevfs_urb)
#define USBDEVFS_DISCARDURB _IO('U', 11)
#define USBDEVFS_REAPURBNDELAY _IOW('U', 13, void*)
#define USBDEVFS_GET_SPEED _IO('U', 31)
struct usbdevfs_setinterface { unsigned int interface; unsigned int altsetting; };
#define USBDEVFS_SETINTERFACE _IOR('U', 4, struct usbdevfs_setinterface)
#endif
