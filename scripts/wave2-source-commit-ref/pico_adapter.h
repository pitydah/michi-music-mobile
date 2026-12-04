#ifndef MICHI_SOURCE_COMMIT_PICO_ADAPTER_H
#define MICHI_SOURCE_COMMIT_PICO_ADAPTER_H
#include "source_commit.h"

/* Raspberry Pi Pico (RP2040), explicit reviewed mapping only, no default pins.
 * Sense inputs are separate physical taps on the AD5545 board. All power,
 * voltage translation, interlock and fail-off circuitry are external. */
typedef struct {
    unsigned out[8];
    unsigned sense_bus[4];
    unsigned interlock, arm, setup_safe;
} mw2p_pico_pins;
typedef struct { mw2p_pico_pins pins; bool initialized; } mw2p_pico_board;
/* Physical setup-safe input must assert and arm must be low during GPIO setup.
 * This does not arm a run, validate the fixture, or provide a USB receiver. */
bool mw2p_pico_io_init(mw2p_pico_board *, const mw2p_pico_pins *, mw2p_io *);
#endif
