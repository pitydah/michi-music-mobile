#include "stream_scheduler.h"
#include <string.h>

static bool drive(void *p, mw2p_pin pin, bool v) { mw2p_stream *s=p; return s->physical.drive(s->physical.ctx,pin,v); }
static bool sense(void *p, mw2p_pin pin, bool *v) { mw2p_stream *s=p; return s->physical.sense(s->physical.ctx,pin,v); }
static bool inter(void *p) { mw2p_stream *s=p; return !atomic_load(&s->fault) && s->physical.interlock(s->physical.ctx); }
static bool arm(void *p) { mw2p_stream *s=p; return s->physical.arm_line(s->physical.ctx); }
static uint64_t now(void *p) { mw2p_stream *s=p; return s->physical.micros(s->physical.ctx); }
static void delay(void *p,uint32_t us) { mw2p_stream *s=p; s->physical.delay_us(s->physical.ctx,us); }
void mw2p_stream_fault(mw2p_stream *s) { atomic_store(&s->fault,true); }
static bool fail(mw2p_stream *s) { mw2p_stream_fault(s); mw2p_abort(&s->ref); return false; }
bool mw2p_stream_init(mw2p_stream *s,mw2p_io io,uint64_t g,const uint8_t scope[32],uint32_t frames) {
    if (!s || s->ref.state!=MW2P_COLD || !io.drive || !io.sense || !io.interlock || !io.arm_line || !io.micros || !io.delay_us) return false;
    s->physical=io;
    atomic_init(&s->write_index,0); atomic_init(&s->read_index,0);
    atomic_init(&s->active,false); atomic_init(&s->armed,false); atomic_init(&s->fault,false);
    /* Do not accept an implementation with blocking atomics on timing path. */
    if (!atomic_is_lock_free(&s->write_index) || !atomic_is_lock_free(&s->read_index) ||
        !atomic_is_lock_free(&s->active) || !atomic_is_lock_free(&s->armed) || !atomic_is_lock_free(&s->fault)) return false;
    mw2p_io wrapped={s,drive,sense,inter,arm,now,delay};
    return mw2p_init(&s->ref,wrapped,g,scope,frames);
}
void mw2p_stream_active(mw2p_stream *s,bool active) {
    bool previous=atomic_exchange(&s->active,active);
    if (!active && (previous || atomic_load(&s->armed))) mw2p_stream_fault(s);
}
bool mw2p_stream_receive(mw2p_stream *s,uint64_t g,const uint8_t *p,size_t n) {
    if (atomic_load(&s->fault)) return false;
    if (g!=s->ref.generation || !atomic_load(&s->active) || !atomic_load(&s->armed) ||
        n>MW2P_STREAM_PACKET_BYTES || n%4u || (n && !p) || n/4u>s->ref.expected-s->received) {
        mw2p_stream_fault(s); return false;
    }
    /* ZLP carries no samples, is neither EOF nor a manufactured frame. */
    if (!n) return true;
    unsigned w=atomic_load_explicit(&s->write_index,memory_order_relaxed);
    unsigned r=atomic_load_explicit(&s->read_index,memory_order_acquire);
    if (w-r>=MW2P_STREAM_SLOTS) { mw2p_stream_fault(s); return false; }
    mw2p_packet *slot=&s->packets[w%MW2P_STREAM_SLOTS];
    memcpy(slot->bytes,p,n); slot->size=(uint8_t)n;
    s->received+=(uint32_t)(n/4u);
    atomic_store_explicit(&s->write_index,w+1u,memory_order_release);
    return !atomic_load(&s->fault);
}
bool mw2p_stream_arm(mw2p_stream *s,uint64_t g,const uint8_t scope[32]) {
    if (!atomic_load(&s->active) || atomic_load(&s->fault) || !mw2p_arm(&s->ref,g,scope)) return fail(s);
    s->armed_at=now(s); atomic_store(&s->armed,true);
    /* Close the race with alternate setting loss during arm. */
    if (!atomic_load(&s->active) || atomic_load(&s->fault)) return fail(s);
    return true;
}
bool mw2p_stream_step(mw2p_stream *s) {
    if (atomic_load(&s->fault) || !mw2p_poll(&s->ref,s->ref.generation)) return fail(s);
    if (s->ref.state==MW2P_READY || s->ref.state==MW2P_DONE) return true;
    if (!atomic_load(&s->active)) return fail(s);
    uint64_t t=now(s);
    if (!s->scheduled && (t<s->armed_at || t-s->armed_at>MW2P_STREAM_START_TIMEOUT_US)) return fail(s);
    if (s->scheduled && t>=s->next_due) {
        if (t-s->next_due>2u || !s->ref.used || !mw2p_tick(&s->ref,s->ref.generation)) return fail(s);
        if (s->ref.state!=MW2P_DONE) {
            if (s->next_due>UINT64_MAX-MW2P_REF_FRAME_US) return fail(s);
            s->next_due+=MW2P_REF_FRAME_US;
        }
        return true;
    }
    /* Don't start packet copying right against the next deadline. */
    if (s->scheduled && s->next_due-t<=8u) return true;
    unsigned r=atomic_load_explicit(&s->read_index,memory_order_relaxed);
    unsigned w=atomic_load_explicit(&s->write_index,memory_order_acquire);
    if (w!=r) {
        mw2p_packet *slot=&s->packets[r%MW2P_STREAM_SLOTS];
        if (slot->size/4u<=MW2P_REF_FIFO_FRAMES-s->ref.used) {
            if (!mw2p_source_packet(&s->ref,s->ref.generation,slot->bytes,slot->size)) return fail(s);
            atomic_store_explicit(&s->read_index,r+1u,memory_order_release);
        }
    }
    uint32_t prefill=s->ref.expected<MW2P_STREAM_PREFILL?s->ref.expected:MW2P_STREAM_PREFILL;
    if (!s->scheduled && s->ref.used>=prefill) {
        s->next_due=now(s); s->scheduled=true;
    }
    return true;
}
