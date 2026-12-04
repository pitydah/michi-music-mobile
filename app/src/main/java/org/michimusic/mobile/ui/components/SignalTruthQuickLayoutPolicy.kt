package org.michimusic.mobile.ui.components

/** KILLCRITIC UI5 contract: no squeezed three-button rows at 320 dp / 200%.
 * Uses the actual available width, not a guessed full-screen width. */
internal fun signalTruthStackThreeChoices(availableWidthDp: Float, fontScale: Float): Boolean =
    !availableWidthDp.isFinite() || availableWidthDp < 330f ||
        !fontScale.isFinite() || fontScale >= 1.3f
