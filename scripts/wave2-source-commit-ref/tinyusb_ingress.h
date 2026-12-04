#ifndef MICHI_SOURCE_COMMIT_TINYUSB_INGRESS_H
#define MICHI_SOURCE_COMMIT_TINYUSB_INGRESS_H
#include "stream_scheduler.h"
/* Optional TinyUSB 0.18.0 device-task binding. Board must provide reviewed
 * full-speed UAC2 PCM16 stereo 8 kHz descriptors, fixed clock, feedback,
 * hardware limiter/arm, and bus reset hook. No software rebind. */
bool mw2p_tinyusb_bind(mw2p_stream *, uint8_t rhport, uint8_t streaming_itf, uint8_t ep_out);
void mw2p_tinyusb_bus_reset(void);
#endif
