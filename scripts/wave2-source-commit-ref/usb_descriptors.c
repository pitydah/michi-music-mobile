#include "tusb.h"
#include "tinyusb_ingress.h"

/* Deterministic FS UAC2 PCM16 stereo 8 kHz descriptors for the reference fixture.
 * VID/PID are reserved placeholder IDs for lab isolation only; production or
 * distribution hardware requires an independently allocated USB-IF pair. */
#define MW2P_USB_VID 0x1209u
#define MW2P_USB_PID 0x0001u
#define MW2P_ITF_AUDIO_CONTROL 0u
#define MW2P_ITF_AUDIO_STREAMING 1u
#define MW2P_EP_AUDIO_OUT 0x01u
#define MW2P_EP_AUDIO_FB  0x81u
#define MW2P_SAMPLE_RATE_HZ 8000u

/* Compile-time contract guards: descriptors and tusb_config.h MUST agree (MW-T13 R1.3 B02). */
_Static_assert(CFG_TUD_AUDIO_ENABLE_FEEDBACK_EP == 1,
               "TUD_AUDIO_SPEAKER_STEREO_FB_DESCRIPTOR requires CFG_TUD_AUDIO_ENABLE_FEEDBACK_EP=1");
_Static_assert(CFG_TUD_AUDIO_ENABLE_EP_OUT == 1,
               "Audio OUT endpoint must remain enabled");
_Static_assert(CFG_TUD_AUDIO_FUNC_1_MAX_SAMPLE_RATE == MW2P_SAMPLE_RATE_HZ,
               "Reference fixture is strictly locked to 8 kHz");
_Static_assert(CFG_TUD_AUDIO_FUNC_1_SAMPLE_RATE == MW2P_SAMPLE_RATE_HZ,
               "Default fixture sample rate must match 8 kHz contract");
_Static_assert(CFG_TUD_AUDIO_FUNC_1_N_CHANNELS_RX == 2,
               "Reference fixture is strictly stereo (2 ch)");
_Static_assert(CFG_TUD_AUDIO_FUNC_1_N_BYTES_PER_SAMPLE_RX == 2,
               "Reference fixture is strictly PCM16 (2 bytes/sample)");
_Static_assert(CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_FS >= 32,
               "EP OUT FS packet size must hold 1 ms @ 8 kHz stereo PCM16 (32 B)");

static tusb_desc_device_t const desc_device = {
    .bLength            = sizeof(tusb_desc_device_t),
    .bDescriptorType    = TUSB_DESC_DEVICE,
    .bcdUSB             = 0x0200,
    .bDeviceClass       = TUSB_CLASS_MISC,
    .bDeviceSubClass    = MISC_SUBCLASS_COMMON,
    .bDeviceProtocol    = MISC_PROTOCOL_IAD,
    .bMaxPacketSize0    = CFG_TUD_ENDPOINT0_SIZE,
    .idVendor           = MW2P_USB_VID,
    .idProduct          = MW2P_USB_PID,
    .bcdDevice          = 0x0100,
    .iManufacturer      = 0x01,
    .iProduct           = 0x02,
    .iSerialNumber      = 0x03,
    .bNumConfigurations = 0x01,
};

uint8_t const *tud_descriptor_device_cb(void) {
    return (uint8_t const *)&desc_device;
}

/* Minimal UAC2 speaker topology using real TinyUSB descriptor primitives:
 * Clock Source -> Input Terminal (USB Streaming) -> Output Terminal (Speaker),
 * plus AS Alt 0 (zero-bandwidth) and AS Alt 1 (Async ISO OUT + Explicit Feedback IN). */
#define MW2P_AC_CS_TOTAL_LEN (TUD_AUDIO_DESC_CLK_SRC_LEN \
    + TUD_AUDIO_DESC_INPUT_TERM_LEN \
    + TUD_AUDIO_DESC_OUTPUT_TERM_LEN)
#define MW2P_ACTUAL_AUDIO_FUNC_DESC_LEN ( \
    TUD_AUDIO_DESC_IAD_LEN \
    + TUD_AUDIO_DESC_STD_AC_LEN \
    + TUD_AUDIO_DESC_CS_AC_LEN \
    + MW2P_AC_CS_TOTAL_LEN \
    + TUD_AUDIO_DESC_STD_AS_INT_LEN \
    + TUD_AUDIO_DESC_STD_AS_INT_LEN \
    + TUD_AUDIO_DESC_CS_AS_INT_LEN \
    + TUD_AUDIO_DESC_TYPE_I_FORMAT_LEN \
    + TUD_AUDIO_DESC_STD_AS_ISO_EP_LEN \
    + TUD_AUDIO_DESC_CS_AS_ISO_EP_LEN \
    + TUD_AUDIO_DESC_STD_AS_ISO_FB_EP_LEN)
_Static_assert(MW2P_ACTUAL_AUDIO_FUNC_DESC_LEN == CFG_TUD_AUDIO_FUNC_1_DESC_LEN,
               "CFG_TUD_AUDIO_FUNC_1_DESC_LEN must match the exact UAC2 descriptor byte length");

#define MW2P_CONFIG_TOTAL_LEN (TUD_CONFIG_DESC_LEN + CFG_TUD_AUDIO_FUNC_1_DESC_LEN)

uint8_t const desc_configuration[] = {
    TUD_CONFIG_DESCRIPTOR(1, 2, 0, MW2P_CONFIG_TOTAL_LEN, 0x00, 100),
    TUD_AUDIO_DESC_IAD(MW2P_ITF_AUDIO_CONTROL, 0x02, 0x00),
    TUD_AUDIO_DESC_STD_AC(MW2P_ITF_AUDIO_CONTROL, 0x00, 0x00),
    TUD_AUDIO_DESC_CS_AC(0x0200, AUDIO_FUNC_DESKTOP_SPEAKER, MW2P_AC_CS_TOTAL_LEN, AUDIO_CS_AS_INTERFACE_CTRL_LATENCY_POS),
    TUD_AUDIO_DESC_CLK_SRC(MW2P_CLOCK_ENTITY_ID, AUDIO_CLOCK_SOURCE_ATT_INT_FIX_CLK, (AUDIO_CTRL_RW << AUDIO_CLOCK_SOURCE_CTRL_CLK_FRQ_POS), 0x01, 0x00),
    TUD_AUDIO_DESC_INPUT_TERM(0x01, AUDIO_TERM_TYPE_USB_STREAMING, 0x00, MW2P_CLOCK_ENTITY_ID, 0x02, AUDIO_CHANNEL_CONFIG_FRONT_LEFT | AUDIO_CHANNEL_CONFIG_FRONT_RIGHT, 0x00, 0x0000, 0x00),
    TUD_AUDIO_DESC_OUTPUT_TERM(0x03, AUDIO_TERM_TYPE_OUT_DESKTOP_SPEAKER, 0x01, 0x01, MW2P_CLOCK_ENTITY_ID, 0x0000, 0x00),
    TUD_AUDIO_DESC_STD_AS_INT(MW2P_ITF_AUDIO_STREAMING, 0x00, 0x00, 0x00),
    TUD_AUDIO_DESC_STD_AS_INT(MW2P_ITF_AUDIO_STREAMING, 0x01, 0x02, 0x00),
    TUD_AUDIO_DESC_CS_AS_INT(0x01, AUDIO_CTRL_NONE, AUDIO_FORMAT_TYPE_I, AUDIO_DATA_FORMAT_TYPE_I_PCM, 0x02, AUDIO_CHANNEL_CONFIG_FRONT_LEFT | AUDIO_CHANNEL_CONFIG_FRONT_RIGHT, 0x00),
    TUD_AUDIO_DESC_TYPE_I_FORMAT(CFG_TUD_AUDIO_FUNC_1_N_BYTES_PER_SAMPLE_RX, 16),
    TUD_AUDIO_DESC_STD_AS_ISO_EP(MW2P_EP_AUDIO_OUT, (uint8_t)((uint8_t)TUSB_XFER_ISOCHRONOUS | (uint8_t)TUSB_ISO_EP_ATT_ASYNCHRONOUS | (uint8_t)TUSB_ISO_EP_ATT_DATA), CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_FS, 0x01),
    TUD_AUDIO_DESC_CS_AS_ISO_EP(AUDIO_CS_AS_ISO_DATA_EP_ATT_NON_MAX_PACKETS_OK, AUDIO_CTRL_NONE, AUDIO_CS_AS_ISO_DATA_EP_LOCK_DELAY_UNIT_UNDEFINED, 0x0000),
    TUD_AUDIO_DESC_STD_AS_ISO_FB_EP(MW2P_EP_AUDIO_FB, CFG_TUD_AUDIO_FUNC_1_EP_FB_SZ_FS, 0x01),
};
_Static_assert(sizeof(desc_configuration) == MW2P_CONFIG_TOTAL_LEN,
               "Configuration descriptor array size must equal MW2P_CONFIG_TOTAL_LEN");

uint8_t const *tud_descriptor_configuration_cb(uint8_t index) {
    (void)index;
    return desc_configuration;
}

static char const *string_desc_arr[] = {
    (const char[]){0x09, 0x04},
    "Michi Music Lab",
    "MW2P Reference Fixture (8kHz PCM16)",
    "MW2P-LAB-0001",
};

static uint16_t _desc_str[32];

uint16_t const *tud_descriptor_string_cb(uint8_t index, uint16_t langid) {
    (void)langid;
    uint8_t chr_count;
    if (index == 0) {
        memcpy(&_desc_str[1], string_desc_arr[0], 2);
        chr_count = 1;
    } else {
        if (index >= sizeof(string_desc_arr) / sizeof(string_desc_arr[0])) return NULL;
        const char *str = string_desc_arr[index];
        chr_count = (uint8_t)strlen(str);
        if (chr_count > 31) chr_count = 31;
        for (uint8_t i = 0; i < chr_count; i++) _desc_str[1 + i] = (uint16_t)str[i];
    }
    _desc_str[0] = (uint16_t)((TUSB_DESC_STRING << 8) | (2 * chr_count + 2));
    return _desc_str;
}
