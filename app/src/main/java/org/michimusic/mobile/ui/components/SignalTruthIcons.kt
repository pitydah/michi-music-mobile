package org.michimusic.mobile.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import org.michimusic.mobile.playback.SignalStageIconKind

/**
 * Uniform 24×24 outline vector glyphs matching MICHI_SIGNAL_TRUTH_AERO_MAQUETA.html
 * and R1.5 §17.4. Drawn in Compose Canvas to preserve exact optical stroke weight
 * (1.9 on a 24-unit viewBox) with zero external dependencies or emoji fallbacks.
 */
@Composable
internal fun SignalTruthGlyph(
    kind: SignalStageIconKind,
    tint: Color,
    discBackground: Color = Color.Transparent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero) {
            when (kind) {
                SignalStageIconKind.SOURCE_FILE -> {
                    val doc = Path().apply {
                        moveTo(13.5f, 3f); lineTo(6f, 3f)
                        quadraticTo(5f, 3f, 5f, 4f); lineTo(5f, 20f)
                        quadraticTo(5f, 21f, 6f, 21f); lineTo(18f, 21f)
                        quadraticTo(19f, 21f, 19f, 20f); lineTo(19f, 8.5f); close()
                        moveTo(13.5f, 3f); lineTo(13.5f, 8.5f); lineTo(19f, 8.5f)
                    }
                    drawPath(doc, tint, style = stroke)
                    val note = Path().apply {
                        moveTo(12f, 11f); lineTo(12f, 16.2f)
                        moveTo(12f, 11.5f); lineTo(15f, 10.7f); lineTo(15f, 15.3f)
                    }
                    drawPath(note, tint, style = stroke)
                    drawOval(tint, topLeft = Offset(9.1f, 15.5f), size = Size(3.0f, 2.0f), style = stroke)
                    drawOval(tint, topLeft = Offset(12.1f, 15.0f), size = Size(3.0f, 2.0f), style = stroke)
                }
                SignalStageIconKind.PCM_WAVE -> {
                    val wave = Path().apply {
                        moveTo(3f, 12f); lineTo(6f, 12f); lineTo(8f, 6f)
                        lineTo(11f, 18f); lineTo(14f, 4f); lineTo(17f, 15f)
                        lineTo(19f, 12f); lineTo(21f, 12f)
                    }
                    drawPath(wave, tint, style = stroke)
                }
                SignalStageIconKind.GAIN_SLIDERS -> {
                    drawLine(tint, Offset(4f, 6f), Offset(20f, 6f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(4f, 12f), Offset(20f, 12f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(4f, 18f), Offset(20f, 18f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    listOf(Offset(9f, 6f), Offset(15f, 12f), Offset(10f, 18f)).forEach { c ->
                        if (discBackground != Color.Transparent) drawCircle(discBackground, radius = 2.2f, center = c)
                        drawCircle(tint, radius = 2.2f, center = c, style = stroke)
                    }
                }
                SignalStageIconKind.PEQ_CURVE -> {
                    val curve = Path().apply {
                        moveTo(3f, 16f); cubicTo(6f, 16f, 7f, 7f, 10f, 7f)
                        cubicTo(13f, 7f, 13.5f, 17f, 16.5f, 17f)
                        cubicTo(18.5f, 17f, 19.5f, 12f, 21f, 12f)
                    }
                    drawLine(tint.copy(alpha = 0.4f), Offset(3f, 12f), Offset(21f, 12f), strokeWidth = 1.4f, cap = StrokeCap.Round)
                    drawPath(curve, tint, style = stroke)
                }
                SignalStageIconKind.CROSSFEED_MERGE -> {
                    val top = Path().apply { moveTo(4f, 7f); lineTo(9f, 7f); cubicTo(13f, 7f, 11f, 17f, 15f, 17f); lineTo(20f, 17f) }
                    val bot = Path().apply { moveTo(4f, 17f); lineTo(9f, 17f); cubicTo(13f, 17f, 11f, 7f, 15f, 7f); lineTo(20f, 7f) }
                    drawPath(top, tint, style = stroke)
                    drawPath(bot, tint, style = stroke)
                }
                SignalStageIconKind.SRC_RESAMPLE -> {
                    val a1 = Path().apply { moveTo(4f, 9f); lineTo(19f, 9f); moveTo(15.5f, 5.5f); lineTo(19f, 9f); lineTo(15.5f, 12.5f) }
                    val a2 = Path().apply { moveTo(20f, 15f); lineTo(5f, 15f); moveTo(8.5f, 11.5f); lineTo(5f, 15f); lineTo(8.5f, 18.5f) }
                    drawPath(a1, tint, style = stroke)
                    drawPath(a2, tint, style = stroke)
                }
                SignalStageIconKind.QUANTIZE_STEPS -> {
                    val steps = Path().apply {
                        moveTo(3f, 18f); lineTo(7.5f, 18f); lineTo(7.5f, 13.5f)
                        lineTo(12f, 13.5f); lineTo(12f, 9f); lineTo(16.5f, 9f)
                        lineTo(16.5f, 5f); lineTo(21f, 5f)
                    }
                    drawPath(steps, tint, style = stroke)
                }
                SignalStageIconKind.POST_DSP_METER -> {
                    drawRoundRect(tint, topLeft = Offset(3.5f, 5f), size = Size(17f, 14f), cornerRadius = CornerRadius(2.2f, 2.2f), style = stroke)
                    val needle = Path().apply { moveTo(12f, 15.5f); lineTo(15.5f, 9.5f) }
                    drawPath(needle, tint, style = stroke)
                    drawCircle(tint, radius = 1.4f, center = Offset(12f, 15.5f))
                }
                SignalStageIconKind.AUDIO_CHIP -> {
                    drawRoundRect(tint, topLeft = Offset(5.5f, 5.5f), size = Size(13f, 13f), cornerRadius = CornerRadius(2f, 2f), style = stroke)
                    drawRoundRect(tint, topLeft = Offset(9f, 9f), size = Size(6f, 6f), cornerRadius = CornerRadius(1f, 1f), style = stroke)
                    listOf(
                        Offset(9f, 3f) to Offset(9f, 5.5f), Offset(15f, 3f) to Offset(15f, 5.5f),
                        Offset(9f, 18.5f) to Offset(9f, 21f), Offset(15f, 18.5f) to Offset(15f, 21f),
                        Offset(3f, 9f) to Offset(5.5f, 9f), Offset(3f, 15f) to Offset(5.5f, 15f),
                        Offset(18.5f, 9f) to Offset(21f, 9f), Offset(18.5f, 15f) to Offset(21f, 15f),
                    ).forEach { (a, b) -> drawLine(tint, a, b, strokeWidth = 1.9f, cap = StrokeCap.Round) }
                }
                SignalStageIconKind.USB_BACKEND -> {
                    drawLine(tint, Offset(12f, 3f), Offset(12f, 21f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    val arrow = Path().apply { moveTo(9.5f, 5.5f); lineTo(12f, 3f); lineTo(14.5f, 5.5f) }
                    drawPath(arrow, tint, style = stroke)
                    val left = Path().apply { moveTo(12f, 16f); lineTo(7f, 12.5f); lineTo(7f, 9.5f) }
                    val right = Path().apply { moveTo(12f, 14f); lineTo(17f, 10.5f); lineTo(17f, 8.5f) }
                    drawPath(left, tint, style = stroke)
                    drawPath(right, tint, style = stroke)
                    drawCircle(tint, radius = 1.4f, center = Offset(7f, 8.5f))
                    drawRoundRect(tint, topLeft = Offset(15.6f, 6.2f), size = Size(2.8f, 2.8f), cornerRadius = CornerRadius(0.5f, 0.5f), style = stroke)
                }
                SignalStageIconKind.SPEAKER_OUTPUT -> {
                    val body = Path().apply {
                        moveTo(4f, 9f); lineTo(4f, 15f); lineTo(8f, 15f)
                        lineTo(13f, 19f); lineTo(13f, 5f); lineTo(8f, 9f); close()
                    }
                    drawPath(body, tint, style = stroke)
                    val arc1 = Path().apply { moveTo(16f, 9f); quadraticTo(18.5f, 12f, 16f, 15f) }
                    val arc2 = Path().apply { moveTo(18f, 5.5f); quadraticTo(22.5f, 12f, 18f, 18.5f) }
                    drawPath(arc1, tint, style = stroke)
                    drawPath(arc2, tint, style = stroke)
                }
                SignalStageIconKind.HEADPHONES_OUTPUT -> {
                    val band = Path().apply {
                        moveTo(4f, 14f); lineTo(4f, 12f)
                        cubicTo(4f, 7.6f, 7.6f, 4f, 12f, 4f)
                        cubicTo(16.4f, 4f, 20f, 7.6f, 20f, 12f)
                        lineTo(20f, 14f)
                    }
                    drawPath(band, tint, style = stroke)
                    drawRoundRect(tint, topLeft = Offset(4f, 13.5f), size = Size(3.6f, 6.5f), cornerRadius = CornerRadius(1.5f, 1.5f), style = stroke)
                    drawRoundRect(tint, topLeft = Offset(16.4f, 13.5f), size = Size(3.6f, 6.5f), cornerRadius = CornerRadius(1.5f, 1.5f), style = stroke)
                }
                SignalStageIconKind.BLUETOOTH_OUTPUT -> {
                    val bt = Path().apply {
                        moveTo(6.5f, 7.5f); lineTo(17.5f, 16.5f); lineTo(12f, 21f)
                        lineTo(12f, 3f); lineTo(17.5f, 7.5f); lineTo(6.5f, 16.5f)
                    }
                    drawPath(bt, tint, style = stroke)
                }
                SignalStageIconKind.STREAM_NETWORK -> {
                    drawCircle(tint, radius = 2.0f, center = Offset(12f, 12f), style = stroke)
                    val innerL = Path().apply { moveTo(8.5f, 8.5f); quadraticTo(6f, 12f, 8.5f, 15.5f) }
                    val innerR = Path().apply { moveTo(15.5f, 8.5f); quadraticTo(18f, 12f, 15.5f, 15.5f) }
                    val outerL = Path().apply { moveTo(5.5f, 5.5f); quadraticTo(1.5f, 12f, 5.5f, 18.5f) }
                    val outerR = Path().apply { moveTo(18.5f, 5.5f); quadraticTo(22.5f, 12f, 18.5f, 18.5f) }
                    drawPath(innerL, tint, style = stroke)
                    drawPath(innerR, tint, style = stroke)
                    drawPath(outerL, tint, style = stroke)
                    drawPath(outerR, tint, style = stroke)
                }
                SignalStageIconKind.FINAL_DEVICE -> {
                    drawRoundRect(tint, topLeft = Offset(6.5f, 3f), size = Size(11f, 18f), cornerRadius = CornerRadius(2.3f, 2.3f), style = stroke)
                    drawLine(tint, Offset(10f, 6f), Offset(14f, 6f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(10.8f, 17.5f), Offset(13.2f, 17.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
internal fun SignalTruthReportGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
            drawRoundRect(tint, topLeft = Offset(5f, 3f), size = Size(14f, 18f), cornerRadius = CornerRadius(2f, 2f), style = stroke)
            drawLine(tint, Offset(8f, 8f), Offset(16f, 8f), strokeWidth = 1.9f, cap = StrokeCap.Round)
            drawLine(tint, Offset(8f, 12f), Offset(16f, 12f), strokeWidth = 1.9f, cap = StrokeCap.Round)
            drawLine(tint, Offset(8f, 16f), Offset(13f, 16f), strokeWidth = 1.9f, cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun SignalTruthChevronGlyph(
    tint: Color,
    expanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.0f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
            val path = Path().apply {
                if (expanded) {
                    moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f)
                } else {
                    moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
                }
            }
            drawPath(path, tint, style = stroke)
        }
    }
}
