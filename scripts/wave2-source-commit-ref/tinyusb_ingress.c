#include "tinyusb_ingress.h"
#include "tusb.h"

/* Exclusive callbacks for the dedicated fixture, not a generic UAC driver.
 * All callbacks, including bus_reset, must execute on the USB producer task. */
static mw2p_stream *stream;
static uint8_t port, interface_number, out_endpoint;
static bool mounted, streaming;
static bool fault(void) { if(stream)mw2p_stream_fault(stream); return false; }
bool mw2p_tinyusb_bind(mw2p_stream *s,uint8_t rhport,uint8_t itf,uint8_t ep) {
    if(stream || !s || s->ref.state!=MW2P_READY || !itf || !ep || ep>15u) return false;
    stream=s; port=rhport; interface_number=itf; out_endpoint=ep; return true;
}
void mw2p_tinyusb_bus_reset(void) {
    mounted=streaming=false;
    if(stream){mw2p_stream_active(stream,false);mw2p_stream_fault(stream);}
}
void tud_mount_cb(void) {
    if(!stream)return;
    if(mounted || tud_speed_get()!=TUSB_SPEED_FULL){(void)fault();return;}
    mounted=true;
}
void tud_umount_cb(void) { mw2p_tinyusb_bus_reset(); }
void tud_suspend_cb(bool remote_wakeup_en) { (void)remote_wakeup_en; mw2p_tinyusb_bus_reset(); }
void tud_resume_cb(void) { /* no implicit rearm */ }
bool tud_audio_set_itf_close_EP_cb(uint8_t rhport,const tusb_control_request_t *req) {
    if(!stream || !req || rhport!=port)return fault();
    if(tu_le16toh(req->wIndex)==interface_number){streaming=false;mw2p_stream_active(stream,false);}
    return true; /* permit endpoint cleanup even on sticky fault */
}
bool tud_audio_set_itf_cb(uint8_t rhport,const tusb_control_request_t *req) {
    if(!stream || !req || rhport!=port)return fault();
    if(tu_le16toh(req->wIndex)!=interface_number)return true;
    uint16_t alt=tu_le16toh(req->wValue);
    if(alt==0){streaming=false;mw2p_stream_active(stream,false);return true;}
    if(alt!=1 || !mounted || streaming || atomic_load(&stream->fault))return fault();
    streaming=true;mw2p_stream_active(stream,true);return !atomic_load(&stream->fault);
}
uint32_t mw2p_tinyusb_configured_sample_rate_hz(void) {
    return MW2P_FIXED_SAMPLE_RATE_HZ;
}
void tud_audio_feedback_params_cb(uint8_t func_id, uint8_t alt_itf, audio_feedback_params_t *params) {
    (void)alt_itf;
    if (!params) { (void)fault(); return; }
    params->method = (func_id == 0u) ? AUDIO_FEEDBACK_METHOD_FREQUENCY_FIXED : AUDIO_FEEDBACK_METHOD_DISABLED;
    params->sample_freq = MW2P_FIXED_SAMPLE_RATE_HZ;
    params->frequency.mclk_freq = MW2P_FIXED_SAMPLE_RATE_HZ * 256u;
}
bool tud_audio_get_req_entity_cb(uint8_t rhport, tusb_control_request_t const *req) {
    if (!stream || !req || rhport != port) return fault();
    uint8_t entity = TU_U16_HIGH(req->wIndex);
    uint8_t ctrl = TU_U16_HIGH(req->wValue);
    if (entity != MW2P_CLOCK_ENTITY_ID) return false;
    if (ctrl == AUDIO_CS_CTRL_SAM_FREQ && req->bRequest == AUDIO_CS_REQ_CUR) {
        audio_control_cur_4_t rate = { .bCur = (int32_t)MW2P_FIXED_SAMPLE_RATE_HZ };
        return tud_audio_buffer_and_schedule_control_xfer(rhport, req, &rate, sizeof(rate));
    }
    if (ctrl == AUDIO_CS_CTRL_SAM_FREQ && req->bRequest == AUDIO_CS_REQ_RANGE) {
        /* Exact packed 14-byte UAC2 Control3 range layout (zero struct padding). */
        uint8_t range[14] = {
            0x01u, 0x00u, /* wNumSubRanges = 1 */
            (uint8_t)(MW2P_FIXED_SAMPLE_RATE_HZ & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 8u) & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 16u) & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 24u) & 0xffu),
            (uint8_t)(MW2P_FIXED_SAMPLE_RATE_HZ & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 8u) & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 16u) & 0xffu),
            (uint8_t)((MW2P_FIXED_SAMPLE_RATE_HZ >> 24u) & 0xffu),
            0x00u, 0x00u, 0x00u, 0x00u, /* bRes = 0 */
        };
        return tud_audio_buffer_and_schedule_control_xfer(rhport, req, range, sizeof(range));
    }
    return false;
}
bool tud_audio_set_req_entity_cb(uint8_t rhport, tusb_control_request_t const *req, uint8_t *buf) {
    if (!stream || !req || rhport != port) return fault();
    uint8_t entity = TU_U16_HIGH(req->wIndex);
    uint8_t ctrl = TU_U16_HIGH(req->wValue);
    if (entity != MW2P_CLOCK_ENTITY_ID || ctrl != AUDIO_CS_CTRL_SAM_FREQ || !buf || req->wLength != 4u) {
        return fault();
    }
    uint32_t requested = (uint32_t)buf[0]
        | ((uint32_t)buf[1] << 8u)
        | ((uint32_t)buf[2] << 16u)
        | ((uint32_t)buf[3] << 24u);
    /* Strictly locked to 8 kHz PCM16 stereo; any other rate fails closed & faults session. */
    if (requested != MW2P_FIXED_SAMPLE_RATE_HZ) return fault();
    return true;
}
bool tud_audio_rx_done_post_read_cb(uint8_t rhport,uint16_t n,uint8_t func,uint8_t ep,uint8_t alt) {
    if(!stream || rhport!=port || func!=0 || ep!=out_endpoint || alt!=1 || !mounted || !streaming ||
       n>MW2P_STREAM_PACKET_BYTES || n%4u || tud_audio_available()!=n)return fault();
    /* Both linear and direct FIFO modes have populated the FIFO at this hook.
     * Refuse partial/coalesced FIFO contents; never pad or silently drop PCM. */
    uint8_t bytes[MW2P_STREAM_PACKET_BYTES];
    if(n && tud_audio_read(bytes,n)!=n)return fault();
    if(tud_audio_available()!=0)return fault();
    return mw2p_stream_receive(stream,stream->ref.generation,bytes,n);
}
