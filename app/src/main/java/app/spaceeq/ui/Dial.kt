package app.spaceeq.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.spaceeq.core.Envelope
import app.spaceeq.core.UiSettings
import app.spaceeq.core.Viz
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The home hero. The cookie moves with the music (lobe depth from level and bass, rotation from the mids,
 * sharpness from the highs); touching it morphs it into a circle that works as a dial for the Space amount.
 */
@Composable
fun SpaceDial(size: Dp, value: Int, label: String, ui: UiSettings, processing: Boolean, onValue: (Int) -> Unit, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val view = LocalView.current
    val current by rememberUpdatedState(value)
    var touching by remember { mutableStateOf(false) }
    val t by animateFloatAsState(if (touching) 1f else 0f, spring(dampingRatio = .55f, stiffness = Spring.StiffnessMediumLow), label = "dialMorph")
    val tick = remember { mutableLongStateOf(0L) }
    val st = remember { floatArrayOf(.18f, .0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f) } // depth, sharp, rotation, ghost rotation, scale pulse, smoothed rms, bass, mid, high
    val cfg by rememberUpdatedState(ui)
    val notePath = remember { PathParser().parsePathString("M18 54V10l30-7v44").toPath() }

    LaunchedEffect(processing) {
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(.05f); last = now
            val c = cfg
            val amp = c.amplitude
            val sp = c.speed
            val f = Viz.frame.value
            val live = processing && amp > 0f
            // attack ~ 0.18 s, release ~ 0.45 s (stretched when the speed is lowered) so the shape follows the music without twitching
            val at = .18f / sp; val rl = .45f / sp
            st[5] = Envelope.step(st[5], if (live) f.rms else 0f, dt, at, rl)
            st[6] = Envelope.step(st[6], if (live) f.bass else 0f, dt, at, rl)
            st[7] = Envelope.step(st[7], if (live) f.mid else 0f, dt, at * 1.5f, rl * 1.5f)
            st[8] = Envelope.step(st[8], if (live) f.high.coerceIn(0f, 1f) else 0f, dt, at * 1.5f, rl * 1.5f)
            st[0] = .15f + amp * (.14f * st[5] + .1f * st[6])
            st[1] = amp * .6f * st[8]
            val speed = (3f + amp * (14f * st[7] + 8f * st[6])) * sp
            st[2] += speed * dt; st[3] -= speed * .5f * dt
            st[4] = amp * .5f * st[6]
            tick.longValue = now
        }
    }

    Canvas(
        modifier.size(size)
            .semantics { contentDescription = "Space control, $label. Touch and turn to change." }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val c = Offset(this.size.width / 2f, this.size.height / 2f)
                    fun ang(p: Offset) = Math.toDegrees(atan2((p.x - c.x).toDouble(), -(p.y - c.y).toDouble())).toFloat()
                    touching = true
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                    var last = ang(down.position)
                    var cur = current.toFloat()
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val ch = ev.changes.firstOrNull() ?: break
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
                    touching = false
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                }
            },
    ) {
        tick.longValue // redraw every frame
        val w = this.size.width
        val c = Offset(w / 2f, w / 2f)
        val r = w / 2f * .88f
        val poly = CookieShape.polygon(st[0], st[1])
        val big = CookieShape.cubicsToPath(CookieShape.morphed(poly, t), c.x, c.y, r * (1f + .04f * st[4]), st[2] * (1f - t))
        drawPath(big, a.container)
        val ghost = CookieShape.cubicsToPath(CookieShape.morphed(CookieShape.polygon(st[0] * 1.2f, st[1]), t), c.x, c.y, r * .8f, st[3] * (1f - t))
        drawPath(ghost, a.primary.copy(alpha = .12f))
        drawIndicator(ui.indicator, value / 100f, c, r, w, big, st[2] * (1f - t), t, a)
        // music note
        val ns = w / 340f
        translate(c.x - 24f * ns, c.y - 30f * ns) {
            scale(ns, ns, pivot = Offset.Zero) {
                val sw = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(notePath, a.text, style = sw)
                drawCircle(a.text, 9f, Offset(9f, 54f), style = sw)
                drawCircle(a.text, 9f, Offset(39f, 47f), style = sw)
            }
        }
        // handle dot on the rim of the dial
        if (t > .01f) {
            val th = value * 3.6f * PI.toFloat() / 180f
            val hr = r
            drawCircle(a.primary.copy(alpha = t), 11f * (w / 340f) * (.6f + .4f * t), Offset(c.x + hr * sin(th), c.y - hr * cos(th)))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawIndicator(
    style: Int, amount: Float, c: Offset, r: Float, w: Float, shape: Path, rot: Float, morph: Float, a: Accent,
) {
    val u = w / 340f
    when (style) {
        0 -> { // thin progress arc just outside the shape
            val ar = w / 2f * .975f
            val sw = Stroke(3.5f * u, cap = StrokeCap.Round)
            val tl = Offset(c.x - ar, c.y - ar); val sz = Size(ar * 2, ar * 2)
            drawArc(a.primary.copy(alpha = .18f), 0f, 360f, false, tl, sz, style = sw)
            if (amount > 0f) drawArc(a.primary, -90f, 360f * amount, false, tl, sz, style = sw)
        }
        1 -> { // notch on the rim
            val th = Math.toRadians((amount * 360.0))
            val i0 = r * .90f; val i1 = r * 1.07f
            drawLine(a.primary, Offset(c.x + i0 * sin(th).toFloat(), c.y - i0 * cos(th).toFloat()), Offset(c.x + i1 * sin(th).toFloat(), c.y - i1 * cos(th).toFloat()), 5f * u, StrokeCap.Round)
        }
        2 -> clipPath(shape) { // inner fill level, bottom up
            val top = c.y + r - 2f * r * amount
            drawRect(a.primary.copy(alpha = .30f), Offset(c.x - r * 1.2f, top), Size(r * 2.4f, c.y + r * 1.2f - top))
        }
        else -> { // lobe tips lit up to the amount
            val n = CookieShape.LOBES
            for (i in 0 until n) {
                val deg = rot + i * 360f / n
                val frac = ((((deg + 90f) % 360f) + 360f) % 360f) / 360f // clockwise from the top
                val th = Math.toRadians(deg.toDouble())
                val rr = r * (1f - .1f * morph) * 1.0f
                val lit = frac <= amount
                drawCircle(if (lit) a.primary else a.primary.copy(alpha = .22f), (if (lit) 7f else 5f) * u, Offset(c.x + rr * cos(th).toFloat(), c.y + rr * sin(th).toFloat()))
            }
        }
    }
}
