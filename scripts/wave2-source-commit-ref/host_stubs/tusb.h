#ifndef MW2P_HOST_TUSB_STUB_H
#define MW2P_HOST_TUSB_STUB_H
#include <stdbool.h>
#include <stdint.h>
typedef struct { uint8_t bRequest; uint16_t wIndex, wValue, wLength; } tusb_control_request_t;
typedef struct {
    uint8_t method;
    uint32_t sample_freq;
    union {
        struct { uint32_t mclk_freq; } frequency;
    };
} audio_feedback_params_t;
typedef struct { int32_t bCur; } audio_control_cur_4_t;
#define TUSB_SPEED_FULL 1
#define AUDIO_FEEDBACK_METHOD_DISABLED 0u
#define AUDIO_FEEDBACK_METHOD_FREQUENCY_FIXED 1u
#define AUDIO_CS_CTRL_SAM_FREQ 1u
#define AUDIO_CS_REQ_CUR 1u
#define AUDIO_CS_REQ_RANGE 2u
#define TU_U16_HIGH(x) ((uint8_t)(((x) >> 8) & 0xffu))
static inline uint16_t tu_le16toh(uint16_t x){return x;}
uint8_t tud_speed_get(void);
uint16_t tud_audio_available(void);
uint16_t tud_audio_read(void *,uint16_t);
bool tud_audio_buffer_and_schedule_control_xfer(uint8_t, const tusb_control_request_t *, void *, uint16_t);
void tud_mount_cb(void);
void tud_umount_cb(void);
void tud_suspend_cb(bool);
void tud_resume_cb(void);
void tud_audio_feedback_params_cb(uint8_t, uint8_t, audio_feedback_params_t *);
bool tud_audio_get_req_entity_cb(uint8_t, const tusb_control_request_t *);
bool tud_audio_set_req_entity_cb(uint8_t, const tusb_control_request_t *, uint8_t *);
bool tud_audio_set_itf_cb(uint8_t,const tusb_control_request_t *);
bool tud_audio_set_itf_close_EP_cb(uint8_t,const tusb_control_request_t *);
bool tud_audio_rx_done_post_read_cb(uint8_t,uint16_t,uint8_t,uint8_t,uint8_t);
#endif
