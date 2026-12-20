#ifndef MICHI_MW2P_TUSB_CONFIG_H
#define MICHI_MW2P_TUSB_CONFIG_H

/* Dedicated FS UAC2 PCM16 stereo 8 kHz single-function fixture configuration.
 * Never enable alongside another USB device class on the same fixture port. */
#ifndef CFG_TUSB_MCU
#define CFG_TUSB_MCU OPT_MCU_RP2040
#endif
#ifndef CFG_TUSB_OS
#define CFG_TUSB_OS OPT_OS_PICO
#endif
#define CFG_TUSB_RHPORT0_MODE (OPT_MODE_DEVICE | OPT_MODE_FULL_SPEED)
#define CFG_TUD_ENDPOINT0_SIZE 64

#define CFG_TUD_AUDIO 1
#define CFG_TUD_CDC 0
#define CFG_TUD_MSC 0
#define CFG_TUD_HID 0
#define CFG_TUD_MIDI 0
#define CFG_TUD_VENDOR 0

/* Strictly bounded to 8 kHz * 2 ch * 2 B = 32 B/ms (36 B max w/ 1-sample drift).
 * Feedback EP is enabled to match TUD_AUDIO_SPEAKER_STEREO_FB_DESCRIPTOR (B02). */
#define CFG_TUD_AUDIO_FUNC_1_N_AS_INT 1
#define CFG_TUD_AUDIO_FUNC_1_CTRL_BUF_SZ 64
#define CFG_TUD_AUDIO_FUNC_1_SAMPLE_RATE 8000
#define CFG_TUD_AUDIO_FUNC_1_N_CHANNELS_RX 2
#define CFG_TUD_AUDIO_FUNC_1_N_BYTES_PER_SAMPLE_RX 2
#define CFG_TUD_AUDIO_FUNC_1_MAX_SAMPLE_RATE 8000
#define CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_FS 36
#define CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_MAX CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_FS
#define CFG_TUD_AUDIO_FUNC_1_EP_OUT_SW_BUF_SZ (CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_MAX * 4)
#define CFG_TUD_AUDIO_ENABLE_EP_OUT 1
#define CFG_TUD_AUDIO_ENABLE_FEEDBACK_EP 1
#define CFG_TUD_AUDIO_FUNC_1_EP_FB_SZ_FS 3
#define CFG_TUD_AUDIO_ENABLE_ENCODING 0
#define CFG_TUD_AUDIO_ENABLE_DECODING 0
/* Exact byte length of the 13 UAC2 descriptors in usb_descriptors.c (verified by _Static_assert). */
#define MW2P_AUDIO_FUNC_DESC_LEN 125
#define CFG_TUD_AUDIO_FUNC_1_DESC_LEN MW2P_AUDIO_FUNC_DESC_LEN

#endif /* MICHI_MW2P_TUSB_CONFIG_H */
