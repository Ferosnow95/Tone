package app.spaceeq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.CurveData
import app.spaceeq.core.CurveModel
import app.spaceeq.core.DeviceCaps
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.Engine
import app.spaceeq.core.EqMath
import app.spaceeq.core.Grid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.sample
import kotlin.math.log10

/**
 * The live response curve. It follows the preview state (the profile as the sliders hold it, not what has been written to
 * the effect yet) and is rebuilt off the main thread at most once per frame; only this Canvas is redrawn.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@Composable
private fun rememberCurve(): State<CurveData> = produceState(CurveData.EMPTY) {
    combine(Engine.profile, Engine.autoEq, Engine.ddc, Engine.route) { p, a, d, r ->
        CurveModel.build(EffectPlan.build(p, DeviceCaps.current(), r.cls, r.kind, a?.profile, d))
    }.sample(16).flowOn(Dispatchers.Default).collect { value = it }
}

private fun xOf(f: Float, w: Float, pad: Float) = pad + (log10(f) - log10(20f)) / (log10(20000f) - log10(20f)) * (w - 2 * pad)

@Composable
fun DockCurve(modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val data = rememberCurve()
    BoxWithConstraints(modifier.semantics { contentDescription = "Live frequency response of the current settings" }) {
        val w = maxWidth
        listOf(100f to "100", 1000f to "1k", 10000f to "10k").forEach { (f, l) ->
            Text(l, color = a.muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomStart).offset(x = w * ((log10(f) - log10(20f)) / (log10(20000f) - log10(20f))) - 8.dp).padding(bottom = 0.dp))
        }
        Canvas(Modifier.fillMaxSize().padding(bottom = 14.dp)) {
            val d = data.value
            val wpx = size.width; val h = size.height; val pad = 6.dp.toPx(); val vpad = 8.dp.toPx()
            val range = CurveModel.range(d)
            fun y(g: Float) = h / 2f - (g / range).coerceIn(-1f, 1f) * (h / 2f - vpad)
            // reverb tail damping: a tinted top-end region, strongest at 20 kHz
            d.reverb?.let { rv ->
                if (rv.hfDamp > 0f) {
                    val x0 = xOf(2000f, wpx, pad)
                    drawRect(Brush.horizontalGradient(listOf(a.primary.copy(alpha = 0f), a.primary.copy(alpha = .06f + .22f * rv.hfDamp)), x0, wpx), Offset(x0, 0f), androidx.compose.ui.geometry.Size(wpx - x0, h))
                }
            }
            listOf(12f, 0f, -12f).filter { it <= range }.forEach { g -> drawLine(if (g == 0f) a.outline else a.surfaceHigh, Offset(0f, y(g)), Offset(wpx, y(g)), strokeWidth = if (g == 0f) 1.2.dp.toPx() else .8.dp.toPx()) }
            listOf(100f, 1000f, 10000f).forEach { f -> drawLine(a.surfaceHigh, Offset(xOf(f, wpx, pad), 0f), Offset(xOf(f, wpx, pad), h), strokeWidth = .8.dp.toPx()) }
            val xs = FloatArray(Grid.N) { xOf(Grid.CENTERS[it], wpx, pad) }
            fun path(g: FloatArray): Path {
                val ys = FloatArray(Grid.N) { y(g[it]) }
                return Path().apply { moveTo(xs[0], ys[0]); EqMath.catmullRom(xs, ys).forEach { cubicTo(it.c1x, it.c1y, it.c2x, it.c2y, it.x, it.y) } }
            }
            val total = path(d.total)
            // reverb wet halo: a soft wide band around the curve, thicker with more wet and longer decay
            d.reverb?.let { rv -> if (rv.halo > 0.02f) drawPath(total, a.primary.copy(alpha = .16f), style = Stroke((4 + 22 * rv.halo).dp.toPx(), cap = StrokeCap.Round)) }
            d.layers.forEach { (_, g) -> drawPath(path(g), a.text.copy(alpha = .22f), style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round)) }
            val area = Path().apply { addPath(total); lineTo(xs[Grid.N - 1], y(0f)); lineTo(xs[0], y(0f)); close() }
            drawPath(area, a.primary.copy(alpha = .14f))
            drawPath(total, a.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        val d = data.value
        Text(
            "EQ ${if (d.preampDb != 0f) "· preamp ${"%.1f".format(d.preampDb)} dB" else ""}", color = a.muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.TopStart),
        )
        val tags = listOfNotNull(d.virtLabel?.let { "$it (stereo image, not dB)" }, d.reverb?.let { "Reverb: tail damping and halo, not EQ" })
        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = a.primary.copy(alpha = .85f), fontSize = 10.sp, maxLines = 1, modifier = Modifier.align(Alignment.TopEnd))
    }
}

