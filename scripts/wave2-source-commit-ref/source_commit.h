#ifndef MICHI_SOURCE_COMMIT_H
#define MICHI_SOURCE_COMMIT_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* Non-listening reference fixture: AD5545, stereo PCM16, 8 kHz only.
 * All operations serialized on the DAC device (never the Android host).
 * One physical boot/arm/run; no software reset or automatic rearm API. */
#define MW2P_REF_RATE 8000u
#define MW2P_REF_FIFO_FRAMES 256u
#define MW2P_REF_FRAME_US 125u
#define MW2P_REF_MAX_FRAMES (MW2P_REF_RATE * 1800u)

typedef enum { MW2P_CS, MW2P_CLK, MW2P_SDI, MW2P_LDAC,
               MW2P_START, MW2P_COMMIT, MW2P_FAULT, MW2P_HEALTHY } mw2p_pin;
typedef struct {
    void *ctx;
    bool (*drive)(void *, mw2p_pin, bool);
    /* For the four DAC bus signals, sense must be a separate physical tap at
     * the DAC pins, never the MCU output latch. */
    bool (*sense)(void *, mw2p_pin, bool *);
    /* External, independently supervised interlock includes RS/power/route,
     * fixed non-listening limiter and sticky fault latch. */
    bool (*interlock)(void *);
    bool (*arm_line)(void *);
    uint64_t (*micros)(void *);
    void (*delay_us)(void *, uint32_t);
} mw2p_io;

typedef enum { MW2P_COLD, MW2P_READY, MW2P_ARMED, MW2P_DONE, MW2P_FAILED } mw2p_state;
typedef struct { uint16_t left, right; } mw2p_frame;
typedef struct {
    mw2p_io io;
    mw2p_state state;
    uint64_t generation;
    uint8_t scope_sha256[32];
    uint32_t expected, accepted, committed;
    size_t read_index, used;
    bool sealed, started, busy;
    uint64_t last_tick;
    mw2p_frame fifo[MW2P_REF_FIFO_FRAMES];
} mw2p_reference;

/* The caller zero-initializes this object exactly once at physical boot.
 * Configure only after independent review of the pin taps and fixture.
 * The scope is a provisioning identity, not proof of content or calibration. */
bool mw2p_init(mw2p_reference *, mw2p_io, uint64_t generation, const uint8_t scope_sha256[32],
               uint32_t expected_frames);
/* Human physical arm AFTER zero MW2P preflight, before explicit Play. */
bool mw2p_arm(mw2p_reference *, uint64_t generation, const uint8_t scope_sha256[32]);
/* Call ONLY from the reviewed USB OUT receive path with original PCM payload
 * and the exact device-side session generation. Never feed underrun filler. */
bool mw2p_source_packet(mw2p_reference *, uint64_t generation, const uint8_t *, size_t);
/* External playback scheduler: one tick per source-rate frame; consumes at
 * most one genuine frame. No idle/repeated samples ever sent to the DAC. */
bool mw2p_tick(mw2p_reference *, uint64_t generation);
/* The finite reviewed run seals only at its pre-provisioned frame count.
 * It never asserts Android natural EOS. Call poll even after final commit until
 * the final measurement has been signed and the fixture is retired. */
bool mw2p_poll(mw2p_reference *, uint64_t generation);
/* Disconnect, reset, invalid packet, loss of route, or cancel: sticky fault. */
void mw2p_abort(mw2p_reference *);
#endif
