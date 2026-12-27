package app.spaceeq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.capture.MeterSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp

private const val TOP_DB = 6f
private const val BOTTOM_DB = -42f

/** Smoothed input and before-limiter levels for both channels, in dB. */
private class Levels(m: MeterSnapshot) {
    val input = floatArrayOf(m.input[0], m.input[1])
    val pre = floatArrayOf(m.beforeLimiter[0], m.beforeLimiter[1])
    var tick by mutableIntStateOf(0)

    fun step(m: MeterSnapshot, dt: Float): Boolean {
        var moving = false
        fun move(a: FloatArray, to: List<Float>, rate: Float) {
            for (c in 0..1) {
                val target = to[c].coerceAtLeast(BOTTOM_DB - 6f)
                val next = a[c] + (target - a[c]) * (1f - exp(-dt * rate))
                if (abs(next - a[c]) > .02f) moving = true
                a[c] = next
            }
        }
        move(input, m.input, 14f); move(pre, m.beforeLimiter, 28f)
        return moving
    }
}

/**
 * Left and right beside the graph. Solid is the input, lighter the level before the limiter, the warning colour what
 * is over 0 dB; the line holds the peak and each channel has its own clip light.
 */
@Composable
fun MeterRail(meters: MeterSnapshot, height: Dp) {
    val a = LocalAccent.current
    val levels = remember { Levels(meters) }
    val now by rememberUpdatedState(meters)
    val still = LocalStillFrame.current != null || LocalCovered.current
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val t = withFrameNanos { it }
            if (levels.step(now, ((t - last) / 1e9f).coerceIn(0f, .05f))) levels.tick++ else delay(60)
            last = t
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (ch in 0..1) Column(Modifier.width(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val name = if (ch == 0) "Left" else "Right"
            Canvas(
                Modifier.width(22.dp).height(height).semantics {
                    contentDescription = "$name level" + if (meters.clip[ch]) ", over full scale" else ""
                },
            ) {
                levels.tick
                val w = size.width; val h = size.height
                val top = 17.dp.toPx(); val body = h - top
                fun y(db: Float) = top + body * (TOP_DB - db.coerceIn(BOTTOM_DB, TOP_DB)) / (TOP_DB - BOTTOM_DB)
                drawRoundRect(if (meters.clip[ch]) a.hot else a.outline, Offset.Zero, Size(w, 11.dp.toPx()), CornerRadius(5.5.dp.toPx()))
                val shape = Path().apply { addRoundRect(RoundRect(0f, top, w, h, CornerRadius(7.dp.toPx()))) }
                drawPath(shape, a.surfaceHigh)
                clipPath(shape) {
                    val pre = levels.pre[ch]
                    drawRect(a.primary.copy(alpha = .4f), Offset(0f, y(pre)), Size(w, h - y(pre)))
                    drawRect(a.primary, Offset(0f, y(levels.input[ch])), Size(w, h - y(levels.input[ch])))
                    if (pre > 0f) drawRect(a.hot, Offset(0f, y(pre)), Size(w, y(0f) - y(pre)))
                    if (meters.hold[ch] > BOTTOM_DB) drawRect(a.text, Offset(0f, y(meters.hold[ch])), Size(w, 2.dp.toPx()))
                }
                drawRect(a.muted, Offset(0f, y(0f)), Size(w, 1.dp.toPx()))
            }
            Text(if (ch == 0) "L" else "R", color = a.muted, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
