#include "pico_adapter.h"
#include "pico/stdlib.h"

static bool usable(unsigned p) { return p <= 22u || (p >= 26u && p <= 28u); }
static bool unique(unsigned p, uint32_t *mask) {
    if (!usable(p) || (*mask & (UINT32_C(1) << p))) return false;
    *mask |= UINT32_C(1) << p;
    return true;
}
static bool output(void *ctx, mw2p_pin p, bool v) {
    mw2p_pico_board *b = ctx;
    if (!b->initialized || (unsigned)p >= 8u) return false;
    gpio_put(b->pins.out[p], v);
    return true;
}
static bool input(void *ctx, mw2p_pin p, bool *v) {
    mw2p_pico_board *b = ctx;
    if (!b->initialized || (unsigned)p >= 4u || !v) return false;
    *v = gpio_get(b->pins.sense_bus[p]);
    return true;
}
static bool interlock(void *ctx) {
    mw2p_pico_board *b = ctx;
    return b->initialized && gpio_get(b->pins.interlock) && !gpio_get(b->pins.setup_safe);
}
static bool arm(void *ctx) {
    mw2p_pico_board *b = ctx;
    return b->initialized && gpio_get(b->pins.arm);
}
static uint64_t micros(void *ctx) { (void)ctx; return time_us_64(); }
static void delay(void *ctx, uint32_t us) { (void)ctx; busy_wait_us_32(us); }
static void make_input(unsigned p) {
    gpio_init(p);
    gpio_set_dir(p, GPIO_IN);
    gpio_disable_pulls(p); // external reviewed fail-off bias, not internal weak pulls
}
bool mw2p_pico_io_init(mw2p_pico_board *b, const mw2p_pico_pins *pins, mw2p_io *io) {
    if (!b || !pins || !io || b->initialized) return false;
    uint32_t mask = 0;
    for (unsigned i = 0; i < 8; ++i) if (!unique(pins->out[i], &mask)) return false;
    for (unsigned i = 0; i < 4; ++i) if (!unique(pins->sense_bus[i], &mask)) return false;
    if (!unique(pins->interlock, &mask) || !unique(pins->arm, &mask) || !unique(pins->setup_safe, &mask)) return false;
    make_input(pins->setup_safe); make_input(pins->arm); make_input(pins->interlock);
    for (unsigned i = 0; i < 4; ++i) make_input(pins->sense_bus[i]);
    // External circuit must hold DAC reset and analog inhibit during setup.
    if (!gpio_get(pins->setup_safe) || gpio_get(pins->arm)) return false;
    b->pins = *pins;
    // Healthy and fault lines first. External latch must be fail-off even
    // before boot and must not be reset by GPIO initialization.
    const unsigned order[8] = { MW2P_HEALTHY, MW2P_FAULT, MW2P_START, MW2P_COMMIT,
                                MW2P_CS, MW2P_CLK, MW2P_SDI, MW2P_LDAC };
    for (unsigned i = 0; i < 8; ++i) {
        unsigned p = order[i];
        if (!gpio_get(pins->setup_safe) || gpio_get(pins->arm)) return false;
        gpio_init(pins->out[p]);
        gpio_put(pins->out[p], p == MW2P_CS || p == MW2P_LDAC);
        gpio_set_dir(pins->out[p], GPIO_OUT);
    }
    if (!gpio_get(pins->setup_safe) || gpio_get(pins->arm)) return false;
    b->initialized = true;
    *io = (mw2p_io){b, output, input, interlock, arm, micros, delay};
    return true;
}
