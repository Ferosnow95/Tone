package app.spaceeq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.Toggle
import androidx.compose.ui.draw.alpha
import app.spaceeq.core.EqMath
import app.spaceeq.core.EqShape
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ToneScreen(chip: String) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val t = profile.tone
    val sw = profile.switches
    var sel by remember { mutableIntStateOf(5) }
    fun setTone(f: (app.spaceeq.core.ToneConfig) -> app.spaceeq.core.ToneConfig) = Engine.updateProfile { p -> p.copy(tone = f(p.tone)) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 112.dp)) {
        ScreenHeader("Tone", "Drag the points to shape it", chip)
        Panes(left = {
            Card { HeaderSwitch("Tone effects", sw.tone, { Engine.setToggle(Toggle.TONE, it) }, "Master switch for EQ, bass, loudness and limiter") }
            Card(Modifier.alpha(if (sw.eqOn) 1f else .55f)) {
                HeaderSwitch("EQ curve", sw.eq, { Engine.setToggle(Toggle.EQ, it) }, if (sw.tone) null else "Held off by the Tone switch")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
                    Text("${EqMath.LABELS[sel]} Hz  ${Fmt.db1(t.gains[sel]).replace(" dB", "")} dB", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Segmented(EqShape.entries.map { it.label }, t.shape.ordinal, { i ->
                    when (val s = EqShape.entries[i]) {
                        EqShape.CUSTOM -> setTone { it.copy(shape = EqShape.CUSTOM) }
                        EqShape.FLAT -> setTone { it.copy(shape = EqShape.FLAT, gains = EqMath.shapeGains(EqShape.FLAT, 100)) }
                        else -> setTone { it.copy(shape = s, base = s, gains = EqMath.shapeGains(s, it.depth)) }
                    }
                })
                EqGraph(t.gains, sel, { sel = it }) { i, g -> setTone { c -> c.copy(shape = EqShape.CUSTOM, gains = c.gains.toMutableList().also { l -> l[i] = g }) } }
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("32", "250", "1k", "4k", "16k").forEach { Text(it, color = a.muted, fontSize = 11.sp) }
                }
                LabeledSlider("Depth", t.depth / 100f, "${t.depth}%", { v ->
                    val d = (v * 100).roundToInt()
                    setTone { it.copy(depth = d, shape = it.base, gains = EqMath.shapeGains(it.base, d)) }
                })
            }
        }, right = {
            Card(Modifier.alpha(if (sw.tone) 1f else .55f)) {
                H2("Bass and loudness")
                LabeledSlider("Bass boost", t.bass / 100f, Fmt.db1(EqMath.bassDb(t.bass)), { v -> setTone { it.copy(bass = (v * 100).roundToInt()) } }, switch = sw.bass, onSwitch = { Engine.setToggle(Toggle.BASS, it) })
                LabeledSlider("Loudness", t.loudness / 100f, Fmt.db1(EqMath.loudnessDb(t.loudness)), { v -> setTone { it.copy(loudness = (v * 100).roundToInt()) } }, switch = sw.loudness, onSwitch = { Engine.setToggle(Toggle.LOUDNESS, it) })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Limiter", color = a.text, fontSize = 16.sp)
                        Text("Stops the V-curve clipping", color = a.muted, fontSize = 13.sp)
                    }
                    FxSwitch(t.limiter, { Engine.setToggle(Toggle.LIMITER, it) }, "Limiter")
                }
            }
        })
    }
}

/** Ten draggable points on a Catmull-Rom curve, +-12 dB. Dragging a point makes the shape Custom. */
@Composable
fun EqGraph(gains: List<Float>, selected: Int, onSelect: (Int) -> Unit, onGain: (Int, Float) -> Unit) {
    val a = LocalAccent.current
    val curGains by androidx.compose.runtime.rememberUpdatedState(gains)
    Canvas(
        Modifier.fillMaxWidth().height(190.dp)
            .semantics { contentDescription = "Ten band equalizer curve. Drag a point up or down." }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat(); val h = size.height.toFloat(); val pad = 18.dp.toPx()
                    fun xOf(i: Int) = pad + i * (w - 2 * pad) / 9f
                    var best = -1; var bd = Float.MAX_VALUE
                    for (i in 0 until 10) { val dx = abs(d.position.x - xOf(i)); if (dx < bd) { bd = dx; best = i } }
                    if (bd > 32.dp.toPx()) return@awaitEachGesture
                    onSelect(best); d.consume()
                    onGain(best, EqMath.yToGain(d.position.y, h, 14.dp.toPx()))
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val ch = ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        onGain(best, EqMath.yToGain(ch.position.y, h, 14.dp.toPx())); ch.consume()
                    }
                }
            },
    ) {
        val w = size.width; val h = size.height; val pad = 18.dp.toPx(); val vpad = 14.dp.toPx()
        listOf(12f, 6f, 0f, -6f, -12f).forEach { g ->
            val y = EqMath.gainToY(g, h, vpad)
            drawLine(if (g == 0f) a.outline else a.surfaceHigh, Offset(0f, y), Offset(w, y), strokeWidth = if (g == 0f) 1.5.dp.toPx() else 1.dp.toPx())
        }
        val xs = FloatArray(10) { pad + it * (w - 2 * pad) / 9f }
        val ys = FloatArray(10) { EqMath.gainToY(gains[it], h, vpad) }
        val curve = Path().apply {
            moveTo(xs[0], ys[0])
            EqMath.catmullRom(xs, ys).forEach { cubicTo(it.c1x, it.c1y, it.c2x, it.c2y, it.x, it.y) }
        }
        val area = Path().apply { addPath(curve); lineTo(xs[9], h); lineTo(xs[0], h); close() }
        drawPath(area, a.primary.copy(alpha = .16f))
        drawPath(curve, a.primary, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        for (i in 0 until 10) {
            val sel = i == selected
            if (sel) drawCircle(a.primary.copy(alpha = .3f), 16.dp.toPx(), Offset(xs[i], ys[i]))
            drawCircle(a.text, (if (sel) 11 else 8).dp.toPx(), Offset(xs[i], ys[i]))
            drawCircle(a.primary, (if (sel) 11 else 8).dp.toPx(), Offset(xs[i], ys[i]), style = Stroke(3.dp.toPx()))
        }
    }
}
