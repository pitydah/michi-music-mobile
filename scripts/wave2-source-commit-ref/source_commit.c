#include "source_commit.h"
#include <string.h>

static bool drive(mw2p_reference *r, mw2p_pin p, bool v) {
    return r->io.drive && r->io.drive(r->io.ctx, p, v);
}
static bool sense(mw2p_reference *r, mw2p_pin p, bool expected) {
    bool v = !expected;
    return r->io.sense && r->io.sense(r->io.ctx, p, &v) && v == expected;
}
static bool safe(mw2p_reference *r) {
    return r->io.interlock && r->io.interlock(r->io.ctx) && r->io.arm_line && r->io.arm_line(r->io.ctx);
}
void mw2p_abort(mw2p_reference *r) {
    if (!r || r->state == MW2P_FAILED) return;
    /* Deassert healthy BEFORE any cleanup. No additional DAC write or latch
     * edge: the external physical limiter must remove energy independently. */
    r->state = MW2P_FAILED;
    (void)drive(r, MW2P_HEALTHY, false);
    (void)drive(r, MW2P_FAULT, true);
    (void)drive(r, MW2P_START, false);
    (void)drive(r, MW2P_COMMIT, false);
    memset(r->fifo, 0, sizeof r->fifo);
    r->used = 0;
}
static bool bad(mw2p_reference *r) { mw2p_abort(r); return false; }
static bool valid_scope(const uint8_t *scope) {
    if (!scope) return false;
    uint8_t bits = 0;
    for (size_t i = 0; i < 32; ++i) bits |= scope[i];
    return bits != 0;
}
static bool bus(mw2p_reference *r, mw2p_pin p, bool v) {
    if (!safe(r) || !drive(r, p, v)) return false;
    r->io.delay_us(r->io.ctx, 1);
    return safe(r) && sense(r, p, v);
}
static bool pulse(mw2p_reference *r, mw2p_pin p) {
    if (!safe(r) || !drive(r, p, true)) return false;
    r->io.delay_us(r->io.ctx, 1);
    return safe(r) && drive(r, p, false);
}
static bool idle_bus(mw2p_reference *r) {
    return sense(r, MW2P_CS, true) && sense(r, MW2P_CLK, false) && sense(r, MW2P_LDAC, true);
}
bool mw2p_init(mw2p_reference *r, mw2p_io io, uint64_t g, const uint8_t scope[32], uint32_t expected_frames) {
    if (!r || r->state != MW2P_COLD) return false;
    r->io = io;
    if (!g || !expected_frames || expected_frames > MW2P_REF_MAX_FRAMES || !valid_scope(scope) || !io.drive || !io.sense || !io.interlock || !io.arm_line || !io.micros || !io.delay_us ||
        !drive(r, MW2P_HEALTHY, false) || !io.interlock(io.ctx) || io.arm_line(io.ctx) ||
        !drive(r, MW2P_START, false) || !drive(r, MW2P_COMMIT, false) || !drive(r, MW2P_FAULT, false) ||
        !idle_bus(r)) return bad(r);
    /* Do not toggle DAC pins at init. The board must be in verified idle,
     * reset released, DAC externally limited, before this module runs. */
    r->generation = g;
    r->expected = expected_frames;
    memcpy(r->scope_sha256, scope, 32);
    r->state = MW2P_READY;
    return drive(r, MW2P_HEALTHY, true) || bad(r);
}
bool mw2p_arm(mw2p_reference *r, uint64_t g, const uint8_t scope[32]) {
    if (!r) return false;
    if (r->state != MW2P_READY || g != r->generation || !scope || memcmp(scope, r->scope_sha256, 32) ||
        !safe(r) || !idle_bus(r) || r->accepted || r->committed || r->used || r->started) return bad(r);
    r->state = MW2P_ARMED;
    return true;
}
bool mw2p_source_packet(mw2p_reference *r, uint64_t g, const uint8_t *data, size_t len) {
    if (!r) return false;
    if (r->state != MW2P_ARMED || r->busy || g != r->generation || !safe(r) || r->sealed || len % 4u ||
        (len && !data)) return bad(r);
    size_t n = len / 4u;
    if (n > MW2P_REF_FIFO_FRAMES - r->used || n > r->expected - r->accepted) return bad(r);
    /* Original PCM16 LE bit pattern, no zero/duplicate special case. */
    for (size_t i = 0; i < n; ++i) {
        size_t slot = (r->read_index + r->used + i) % MW2P_REF_FIFO_FRAMES;
        r->fifo[slot].left = (uint16_t)(data[4*i] | ((uint16_t)data[4*i+1] << 8));
        r->fifo[slot].right = (uint16_t)(data[4*i+2] | ((uint16_t)data[4*i+3] << 8));
    }
    r->used += n;
    r->accepted += (uint32_t)n;
    r->sealed = r->accepted == r->expected;
    return true;
}
/* AD5545 Rev I tables 4,6,7: 18-bit MSB-first; CS rising loads one
 * input register; LDAC stays high until both channels have loaded. The
 * XOR maps two's-complement PCM to the reviewed bipolar offset-binary DAC
 * transfer. This is a register mapping, not digital attenuation or resampling. */
static bool load(mw2p_reference *r, unsigned channel, uint16_t pcm) {
    uint32_t word = ((uint32_t)channel << 16) | (uint32_t)(pcm ^ UINT16_C(0x8000));
    if (!idle_bus(r) || !bus(r, MW2P_CS, false)) return false;
    for (int bit = 17; bit >= 0; --bit) {
        bool v = ((word >> bit) & 1u) != 0;
        if (!bus(r, MW2P_SDI, v) || !sense(r, MW2P_CS, false) ||
            !sense(r, MW2P_LDAC, true) || !sense(r, MW2P_CLK, false) || !bus(r, MW2P_CLK, true) ||
            !sense(r, MW2P_SDI, v) || !safe(r) || !drive(r, MW2P_CLK, false)) return false;
    }
    r->io.delay_us(r->io.ctx, 1);
    return sense(r, MW2P_CLK, false) && sense(r, MW2P_LDAC, true) && bus(r, MW2P_CS, true);
}
bool mw2p_tick(mw2p_reference *r, uint64_t g) {
    if (!r) return false;
    if (r->state != MW2P_ARMED || r->busy || g != r->generation || !safe(r)) return bad(r);
    if (!r->used) {
        if (r->sealed) { r->state = MW2P_DONE; return true; }
        /* Pre-start buffering is not a frame. Once started, missing source
         * on a scheduled tick is terminal; never generate silence/repeats. */
        return !r->started || bad(r);
    }
    r->busy = true;
    uint64_t begin = r->io.micros(r->io.ctx);
    if (r->started && (begin < r->last_tick || begin - r->last_tick < MW2P_REF_FRAME_US - 2u ||
        begin - r->last_tick > MW2P_REF_FRAME_US + 2u)) return bad(r);
    if (!r->started) {
        if (!idle_bus(r) || !pulse(r, MW2P_START)) return bad(r);
        r->started = true; // physical START strictly precedes first LDAC
    }
    mw2p_frame f = r->fifo[r->read_index];
    if (!load(r, 1, f.left) || !load(r, 2, f.right) || !idle_bus(r)) return bad(r);
    // Fixed update offset within each 125us reference slot. Late loading is
    // a fault, never compensated with extra updates or a guessed frame count.
    uint64_t loaded = r->io.micros(r->io.ctx);
    if (loaded < begin || loaded - begin > 110u) return bad(r);
    r->io.delay_us(r->io.ctx, (uint32_t)(110u - (loaded - begin)));
    uint64_t update = r->io.micros(r->io.ctx);
    if (update < begin || update - begin < 110u || update - begin > 112u ||
        !idle_bus(r) || !bus(r, MW2P_LDAC, false) || !bus(r, MW2P_LDAC, true)) return bad(r);
    /* Only after observed physical low/high LDAC transition. This witnesses
     * the reference DAC's register update interface, not analog settling. */
    uint64_t end = r->io.micros(r->io.ctx);
    if (end < begin || end - begin >= MW2P_REF_FRAME_US - 2u || !pulse(r, MW2P_COMMIT)) return bad(r);
    end = r->io.micros(r->io.ctx);
    if (end < begin || end - begin >= MW2P_REF_FRAME_US - 2u || !safe(r)) return bad(r);
    r->fifo[r->read_index] = (mw2p_frame){0,0};
    r->read_index = (r->read_index + 1u) % MW2P_REF_FIFO_FRAMES;
    --r->used;
    ++r->committed;
    r->last_tick = begin;
    r->busy = false;
    if (r->sealed && !r->used) r->state = MW2P_DONE;
    return true;
}
bool mw2p_poll(mw2p_reference *r, uint64_t g) {
    if (!r) return false;
    if (r->state == MW2P_FAILED || r->state == MW2P_COLD) return false;
    if (g != r->generation || r->busy || !r->io.interlock(r->io.ctx) || !idle_bus(r) ||
        ((r->state == MW2P_ARMED || r->state == MW2P_DONE) && !safe(r))) return bad(r);
    return true;
}
