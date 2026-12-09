#ifndef MICHI_SOURCE_COMMIT_STREAM_SCHEDULER_H
#define MICHI_SOURCE_COMMIT_STREAM_SCHEDULER_H
#include "source_commit.h"
#include <stdatomic.h>

/* Single USB task producer, single DAC scheduler owner; no reset/rearm.
 * Board integration must independently latch loss of interlock/route/power.
 * Packet storage stays owned until the consumer publishes its read index. */
#define MW2P_STREAM_SLOTS 32u
#define MW2P_STREAM_PACKET_BYTES 36u
#define MW2P_STREAM_PREFILL 32u
#define MW2P_STREAM_START_TIMEOUT_US 5000000u

typedef struct { uint8_t bytes[MW2P_STREAM_PACKET_BYTES]; uint8_t size; } mw2p_packet;
typedef struct {
    mw2p_reference ref;
    mw2p_io physical;
    atomic_uint write_index, read_index;
    atomic_bool active, armed, fault;
    uint32_t received; /* producer only */
    uint64_t armed_at, next_due; /* owner only */
    bool scheduled;
    mw2p_packet packets[MW2P_STREAM_SLOTS];
} mw2p_stream;
/* Call exactly once on zero-initialized storage before starting USB task. */
bool mw2p_stream_init(mw2p_stream *, mw2p_io, uint64_t, const uint8_t [32], uint32_t);
/* USB producer: active means mounted AND streaming alternate setting active.
 * Any loss after arming is irrevocable, including after last commit. */
void mw2p_stream_active(mw2p_stream *, bool);
void mw2p_stream_fault(mw2p_stream *);
bool mw2p_stream_receive(mw2p_stream *, uint64_t, const uint8_t *, size_t);
/* DAC owner only. Human physical arm still mandatory. */
bool mw2p_stream_arm(mw2p_stream *, uint64_t, const uint8_t [32]);
/* Call continuously, never from USB IRQ. No catch-up, no artificial PCM. */
bool mw2p_stream_step(mw2p_stream *);
#endif
