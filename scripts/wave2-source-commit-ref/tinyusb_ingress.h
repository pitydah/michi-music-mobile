#ifndef MICHI_SOURCE_COMMIT_TINYUSB_INGRESS_H
#define MICHI_SOURCE_COMMIT_TINYUSB_INGRESS_H
#include "stream_scheduler.h"
/* Optional TinyUSB 0.18.0 device-task binding. Board must provide reviewed
 * full-speed UAC2 PCM16 stereo 8 kHz descriptors, fixed clock entity (0x04),
 * async feedback EP (0x81), hardware limiter/arm, and bus reset hook. */
#define MW2P_FIXED_SAMPLE_RATE_HZ 8000u
#define MW2P_CLOCK_ENTITY_ID 0x04u
bool mw2p_tinyusb_bind(mw2p_stream *, uint8_t rhport, uint8_t streaming_itf, uint8_t ep_out);
void mw2p_tinyusb_bus_reset(void);
uint32_t mw2p_tinyusb_configured_sample_rate_hz(void);
#endif
