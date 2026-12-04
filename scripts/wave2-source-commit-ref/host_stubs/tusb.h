#ifndef MW2P_HOST_TUSB_STUB_H
#define MW2P_HOST_TUSB_STUB_H
#include <stdbool.h>
#include <stdint.h>
typedef struct { uint16_t wIndex,wValue; } tusb_control_request_t;
#define TUSB_SPEED_FULL 1
static inline uint16_t tu_le16toh(uint16_t x){return x;}
uint8_t tud_speed_get(void);
uint16_t tud_audio_available(void);
uint16_t tud_audio_read(void *,uint16_t);
void tud_mount_cb(void);
void tud_umount_cb(void);
void tud_suspend_cb(bool);
void tud_resume_cb(void);
bool tud_audio_set_itf_cb(uint8_t,const tusb_control_request_t *);
bool tud_audio_set_itf_close_EP_cb(uint8_t,const tusb_control_request_t *);
bool tud_audio_rx_done_post_read_cb(uint8_t,uint16_t,uint8_t,uint8_t,uint8_t);
#endif
