package org.futo.voiceinput.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

// Decorative pictures in theme colours. Each is drawn on a fixed grid and scaled to the canvas.

@Composable
private fun Picture(modifier: Modifier, width: Float, draw: DrawScope.() -> Unit) {
    Canvas(modifier) { scale(size.width / width, pivot = Offset.Zero, block = draw) }
}

private fun DrawScope.box(color: Color, x: Float, y: Float, w: Float, h: Float, radius: Float) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(radius))

private fun DrawScope.line(color: Color, width: Float, x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(color, Offset(x1, y1), Offset(x2, y2), width, StrokeCap.Round)

private fun DrawScope.voice(color: Color, x: Float, middle: Float, bar: Float, step: Float, heights: List<Float>) =
    heights.forEachIndexed { index, height ->
        box(color, x + index * step, middle - height / 2, bar, height, bar / 2)
    }

/** Speech goes in on the left and comes out as text on the right. */
@Composable
fun VoiceToTextPicture(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val page = cardColor()
    Picture(modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(300f / 116f), 300f) {
        val center = Offset(56f, 58f)
        drawCircle(colors.outlineVariant, 54f, center, style = Stroke(1.5f))
        drawCircle(colors.outlineVariant.copy(alpha = 0.5f), 43f, center)
        drawCircle(Brush.linearGradient(listOf(colors.tertiary, colors.primary), Offset(30f, 30f), Offset(82f, 86f)), 31f, center)
        box(page, 48f, 39f, 16f, 25f, 8f)
        drawArc(page, 0f, 180f, false, Offset(42f, 42f), Size(28f, 28f), style = Stroke(3.6f, cap = StrokeCap.Round))
        line(page, 3.6f, 56f, 70f, 56f, 78f)
        voice(colors.primary, 121f, 58f, 6f, 11f, listOf(14f, 30f, 50f, 26f, 40f, 18f, 8f))
        box(colors.onSurface, 200f, 24f, 90f, 64f, 12f)
        drawPath(Path().apply { moveTo(216f, 86f); lineTo(216f, 102f); lineTo(232f, 86f); close() }, colors.onSurface)
        box(page, 212f, 40f, 62f, 6f, 3f)
        box(page.copy(alpha = 0.45f), 212f, 53f, 50f, 6f, 3f)
        box(page.copy(alpha = 0.45f), 212f, 66f, 34f, 6f, 3f)
    }
}

@Composable
fun ModelPicture(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Picture(modifier.size(68.dp, 50.dp), 74f) {
        box(colors.tertiary, 2f, 2f, 66f, 48f, 13f)
        voice(colors.onTertiary, 14f, 26f, 5f, 9.5f, listOf(10f, 22f, 14f, 26f, 12f))
    }
}

/** Rough writing becomes neat lines. */
@Composable
fun CleanupPicture(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val page = cardColor()
    Picture(modifier.size(68.dp, 50.dp), 74f) {
        box(colors.onSurface, 2f, 2f, 48f, 48f, 9f)
        val rough = Path().apply {
            moveTo(10f, 14f)
            repeat(4) { relativeQuadraticTo(4f, if (it % 2 == 0) -6f else 6f, 8f, 0f) }
        }
        drawPath(rough, page.copy(alpha = 0.45f), style = Stroke(4f, cap = StrokeCap.Round))
        line(page, 4.5f, 10f, 27f, 42f, 27f)
        line(page, 4.5f, 10f, 38f, 32f, 38f)
        line(colors.primary, 7f, 42f, 43f, 62f, 21f)
        val star = Path().apply {
            moveTo(66f, 2f); lineTo(68f, 8f); lineTo(74f, 10f); lineTo(68f, 12f)
            lineTo(66f, 18f); lineTo(64f, 12f); lineTo(58f, 10f); lineTo(64f, 8f); close()
        }
        drawPath(star, colors.primary)
    }
}

/** Speech, then silence of [seconds] when the app stops by itself, then the stop button. */
@Composable
fun AutoStopPicture(seconds: Int?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Picture(modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(300f / 60f), 300f) {
        val heights = listOf(16f, 34f, 52f, 30f, 44f, 22f, 38f, 50f, 26f, 40f, 18f, 32f, 48f, 24f, 36f, 14f, 28f, 20f)
        // Longer patience leaves a longer gap. Without auto-stop, the voice runs up to the button.
        val bars = if (seconds == null) heights.size else 16 - seconds * 3
        voice(colors.primary, 14f, 30f, 6f, 12f, heights.take(bars))
        if (seconds != null) drawLine(
            SolidColor(colors.outline), Offset(14f + bars * 12f + 8f, 30f), Offset(236f, 30f), 3f, StrokeCap.Round,
            PathEffect.dashPathEffect(floatArrayOf(0.1f, 9f))
        )
        box(colors.tertiary, 250f, 13f, 34f, 34f, 10f)
        box(colors.onTertiary, 261f, 24f, 12f, 12f, 2.5f)
    }
}

/** A small app page in [colors]: a title, a card and the microphone button. */
@Composable
fun ThemePicture(colors: ColorScheme, modifier: Modifier = Modifier) {
    Picture(modifier.fillMaxWidth().aspectRatio(150f / 92f), 150f) {
        box(colors.background, 0f, 0f, 150f, 92f, 10f)
        drawRoundRect(colors.outlineVariant, Offset.Zero, Size(150f, 92f), CornerRadius(10f), style = Stroke(1.5f))
        box(colors.onBackground, 12f, 12f, 46f, 6f, 3f)
        box(cardColor(colors), 12f, 27f, 126f, 53f, 9f)
        box(colors.onSurface, 22f, 38f, 52f, 5f, 2.5f)
        box(colors.onSurfaceVariant, 22f, 50f, 40f, 4f, 2f)
        box(colors.secondaryContainer, 22f, 62f, 28f, 9f, 4.5f)
        drawCircle(colors.primary, 17f, Offset(112f, 53.5f))
        box(colors.onPrimary, 108.5f, 44f, 7f, 12f, 3.5f)
        line(colors.onPrimary, 2f, 112f, 59f, 112f, 62f)
    }
}
