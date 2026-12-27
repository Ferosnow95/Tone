package app.spaceeq.ui

import android.animation.ValueAnimator
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.spaceeq.core.Envelope
import app.spaceeq.core.HeroShapes
import app.spaceeq.core.UiSettings
import app.spaceeq.core.Viz
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val STEPS = 192
private val COS = FloatArray(STEPS) { cos(it * 2 * PI / STEPS).toFloat() }
private val SIN = FloatArray(STEPS) { sin(it * 2 * PI / STEPS).toFloat() }

/** Motion state carried between frames: seconds, rotation, energy. */
private class HeroMotion { var t = 1.1f; var rot = 0f; var bass = 0f }

/** The home hero: a slowly moving shape filled to the Space amount, the number in the middle. Turn it to set the amount. */
@Composable
fun HeroDial(size: Dp, value: Int, label: String, ui: UiSettings, on: Boolean, processing: Boolean, onValue: (Int) -> Unit, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val view = LocalView.current
    val current by rememberUpdatedState(value)
    val cfg by rememberUpdatedState(ui)
    val isProcessing by rememberUpdatedState(processing)
    val motion = remember { HeroMotion() }
    val tick = remember { mutableLongStateOf(0L) }
    val owner = LocalLifecycleOwner.current
    val animate = on && !ui.reduceMotion && LocalStillFrame.current == null && !LocalCovered.current

    LaunchedEffect(animate, owner) {
        if (!animate) { motion.bass = 0f; tick.longValue++; return@LaunchedEffect }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // checked on every return to the screen, as the system setting may have changed
            if (!ValueAnimator.areAnimatorsEnabled()) return@repeatOnLifecycle
            var last = withFrameNanos { it }
            while (isActive) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9f).coerceIn(0f, .05f); last = now
                val c = cfg
                val target = if (isProcessing) Viz.frame.value.bass else 0f
                motion.bass = Envelope.step(motion.bass, target, dt, .25f / c.speed, .7f / c.speed)
                motion.t += dt * c.speed * .6f
                motion.rot += dt * c.speed * (.04f + .08f * motion.bass * c.amplitude)
                tick.longValue = now
            }
        }
    }

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val number = remember(value, size, density) {
        val px = with(density) { size.toPx() }
        measurer.measure(value.toString(), TextStyle(fontFamily = GoogleSansFlex, fontWeight = FontWeight.SemiBold, fontSize = with(density) { (px * .17f).toSp() }))
    }
    val outline = remember { Path() }
    val wave = remember { Path() }

    Canvas(
        modifier.size(size)
            .semantics {
                contentDescription = "Space control, $label. Touch and turn to change."
                stateDescription = "$value percent"
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..100f)
                setProgress { v -> onValue(v.roundToInt().coerceIn(0, 100)); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val c = Offset(this.size.width / 2f, this.size.height / 2f)
                    fun ang(p: Offset) = Math.toDegrees(atan2((p.x - c.x).toDouble(), -(p.y - c.y).toDouble())).toFloat()
                    // only the round dial takes the touch, so the corners of its square still scroll the page
                    if ((down.position - c).getDistance() > this.size.width * .46f) return@awaitEachGesture
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                    var last = ang(down.position)
                    var cur = current.toFloat()
                    down.consume()
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        val a2 = ang(ch.position)
                        var d = a2 - last
                        if (d > 180f) d -= 360f; if (d < -180f) d += 360f
                        last = a2
                        val before = cur.roundToInt()
                        cur = (cur + d / 360f * 100f).coerceIn(0f, 100f)
                        val after = cur.roundToInt()
                        if (after != before) {
                            onValue(after)
                            view.performHapticFeedback(if (after % 5 == 0) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.TEXT_HANDLE_MOVE)
                        }
                        ch.consume()
                    }
                    app.spaceeq.core.Engine.endGesture()
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                }
            },
    ) {
        tick.longValue // redraw with the motion
        val w = this.size.width
        val mid = w / 2f
        val r = w * .36f * (.7f + .3f * ((ui.size - .6f) / .4f).coerceIn(0f, 1f))
        val e = if (on) motion.bass * ui.amplitude * .8f else 0f
        val shape = ui.hero
        fun trace(scale: Float) {
            outline.rewind()
            for (i in 0 until STEPS) {
                val z = i * 2f * PI.toFloat() / STEPS
                val rr = r * scale * HeroShapes.radius(shape, z + motion.rot, motion.t, e)
                val x = mid + rr * COS[i]; val y = mid + rr * SIN[i]
                if (i == 0) outline.moveTo(x, y) else outline.lineTo(x, y)
            }
            outline.close()
        }
        if (shape == HeroShapes.RIPPLE) for (i in 3 downTo 1) {
            trace(1f + i * .09f * (.6f + e))
            drawPath(outline, a.primary, alpha = .16f)
        }
        trace(1f)
        drawPath(outline, a.container)
        val amount = value / 100f
        val corner = Offset(mid - number.size.width / 2f, mid - number.size.height / 2f)
        drawText(number, a.text, corner)
        clipPath(outline) {
            val level = mid + r * 1.15f - amount * r * 2.3f
            wave.rewind()
            wave.moveTo(0f, w)
            val unit = w / 250f
            val amp = (3f + 5f * e) * unit
            var x = 0f
            while (x < w + 6f * unit) {
                wave.lineTo(x, level + sin(x / (26f * unit) + motion.t * 1.6f) * amp)
                x += 6f * unit
            }
            wave.lineTo(w, w)
            wave.close()
            drawPath(wave, a.primary)
            // the part of the number under the fill takes the colour that reads on it
            clipPath(wave) { drawText(number, a.onPrimary, corner) }
        }
    }
}
