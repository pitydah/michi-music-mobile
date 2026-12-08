package org.michimusic.mobile.ui.components

/** Measured bounds of the surface, after the platform dialog margins. */
internal data class UI9ModalListGeometry(
    val viewportHeightDp: Float,
    val horizontalPaddingDp: Float,
    val verticalPaddingDp: Float,
    val footerHeightLimitDp: Float?,
)

/** A pinned footer must leave a real list viewport; very short windows use a single
 * lazy list with a footer item instead. A bounded fallback only handles an
 * unbounded parent; it never replaces a finite smaller constraint. */
internal fun ui9ModalListGeometry(widthDp: Float, heightDp: Float, hasFooter: Boolean): UI9ModalListGeometry {
    val width = if (widthDp.isFinite()) widthDp.coerceAtLeast(0f) else 560f
    val height = if (heightDp.isFinite()) heightDp.coerceIn(0f, 720f) else 720f
    val horizontal = ((width - 48f) / 2f).coerceIn(0f, 20f)
    val vertical = ((height - 48f) / 2f).coerceIn(0f, 8f)
    val footer = if (hasFooter && height >= 144f) {
        (height * 0.45f).coerceIn(64f, height - 64f)
    } else null
    return UI9ModalListGeometry(height, horizontal, vertical, footer)
}
