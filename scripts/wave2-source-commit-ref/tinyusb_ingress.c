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
