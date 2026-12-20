#include "pico/stdlib.h"
#include "tusb.h"
#include "pico_adapter.h"
#include "stream_scheduler.h"
#include "tinyusb_ingress.h"

/* Fail-closed reference firmware entrypoint (MW-T13 / USB12 C07.1-C07.2).
 * Requires an independently reviewed board pin & session header supplied via
 * -DMW2P_BOARD_PROFILE_HEADER="reviewed_profile.h". Zero default GPIO pins,
 * zero default session keys, and zero automatic arming. */
#ifndef MW2P_BOARD_PROFILE_HEADER
#error "MW2P_BOARD_PROFILE_HEADER must name an independently reviewed board profile header (no default pins)."
#endif
#include MW2P_BOARD_PROFILE_HEADER

static mw2p_pico_board g_board;
static mw2p_stream g_stream;

int main(void) {
    mw2p_io io = {0};
    if (!mw2p_pico_io_init(&g_board, &MW2P_REVIEWED_PINS, &io)) {
        for (;;) tight_loop_contents();
    }
    if (!mw2p_stream_init(
            &g_stream,
            io,
            MW2P_REVIEWED_GENERATION,
            MW2P_REVIEWED_DIGEST,
            MW2P_REVIEWED_EXPECTED_FRAMES)) {
        for (;;) tight_loop_contents();
    }
    if (!mw2p_tinyusb_bind(
            &g_stream,
            0u,
            MW2P_REVIEWED_STREAMING_ITF,
            MW2P_REVIEWED_EP_OUT)) {
        mw2p_stream_fault(&g_stream);
        for (;;) tight_loop_contents();
    }
    tusb_init();
    for (;;) {
        tud_task();
        /* Non-blocking single-owner scheduler step; physical arm remains mandatory. */
        (void)mw2p_stream_step(&g_stream);
    }
}
