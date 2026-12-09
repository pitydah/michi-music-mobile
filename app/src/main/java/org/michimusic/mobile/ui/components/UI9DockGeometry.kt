package org.michimusic.mobile.ui.components

import kotlin.math.min

/** Measured window geometry; never infer available space from the device category. */
internal fun ui9DockWindowWidth(measured: Float, fallback: Int, fontScale: Float): Int {
    val width = if (measured.isFinite() && measured >= 0f) measured.toInt()
        else fallback.coerceAtLeast(0)
    val cap = if (fontScale.isFinite() && fontScale <= 1.02f) 520 else 720
    return width.coerceIn(0, cap)
}

internal data class UI9DockGeometry(
    val surfaceWidth: Int, val innerPadding: Int, val columns: Int,
    val scroll: Boolean, val rowHeight: Int, val height: Int, val scrollTargetWidth: Int,
)

/** A short window must not lose navigation to an oversized stacked dock.
 * On narrow/short windows, native horizontal scroll preserves full hitboxes.
 * Ordinary 320–520dp phone layouts retain the existing Aero arrangement. */
internal fun ui9DockGeometry(width: Int, height: Float, fontScale: Float, count: Int,
                            stacked: Boolean, normalHeight: Int): UI9DockGeometry {
    require(count >= 0)
    val w = width.coerceAtLeast(0)
    val outer = if (w <= 340) 10 else 16
    val surface = (w - outer * 2).coerceAtLeast(0)
    val normalInner = if (w <= 340) 4 else 8
    val normalCapacity = (surface - normalInner * 2).coerceAtLeast(0) / 48
    val stackedCapacity = (surface - 16).coerceAtLeast(0) / 52 // 48 + 2dp each side
    val desiredColumns = if (count >= 5) 3 else 2
    val useStack = stacked || count > normalCapacity
    // A single row is rendered as one row of `count` tabs; `columns` is only a
    // stacking property. Reporting 3 columns while not stacking used to route
    // five tabs into the stacked branch unconditionally.
    val columns = if (useStack) min(desiredColumns, stackedCapacity) else count
    val stackFits = columns > 0 && count <= columns * 2
    val short = height.isFinite() && height > 0f && height < 360f
    val scroll = count > 0 && useStack && (!stackFits || short)
    val scale = fontScale.takeIf { it.isFinite() && it >= 1f }?.coerceAtMost(3f) ?: 2f
    val scrollTarget = (48f * scale + 16f).toInt().coerceAtLeast(64)
    return when {
        scroll -> {
            val row = maxOf(48, normalHeight - 16, if (scale >= 1.7f) 88 else 48)
            UI9DockGeometry(surface, normalInner, count, true, row, row + 16, scrollTarget)
        }
        useStack && count > 0 -> {
            val h = if (count >= 5 && scale >= 1.7f) 190 else 144
            UI9DockGeometry(surface, 8, columns, false, (h - 8) / 2 - 4, h, scrollTarget)
        }
        else -> {
            val row = maxOf(48, normalHeight - 16)
            UI9DockGeometry(surface, normalInner, count, false, row, row + 16, scrollTarget)
        }
    }
}
