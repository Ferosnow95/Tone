package app.spaceeq.ui

import android.view.HapticFeedbackConstants
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.graphics.PathEffect
import app.spaceeq.core.PeqChannel
import app.spaceeq.core.PeqBand
import app.spaceeq.core.ParametricConfig
import app.spaceeq.core.Parametric
import app.spaceeq.core.Biquad
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import app.spaceeq.core.GamepadKeys
import app.spaceeq.core.GraphKey
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.spaceeq.core.CaptureFx
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.mutableLongStateOf
import android.os.SystemClock
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.spaceeq.capture.CaptureController
import app.spaceeq.capture.CaptureUserService
import app.spaceeq.capture.MeterSnapshot
import app.spaceeq.core.CurveData
import app.spaceeq.core.CurveModel
import app.spaceeq.core.DeviceCaps
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.EqMath
import app.spaceeq.core.EqShape
import app.spaceeq.core.GraphMath
import app.spaceeq.core.Grid
import app.spaceeq.core.SpectrumBands
import app.spaceeq.core.SpectrumFft
import app.spaceeq.core.SpectrumSmoother
import app.spaceeq.core.SpectrumTap
import app.spaceeq.core.Toggle
import app.spaceeq.core.UiSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Fixed state for rendering the screens without engines: band levels for the spectrum, and nothing animates. */
class StillFrame(val spectrum: FloatArray)

val LocalStillFrame = compositionLocalOf<StillFrame?> { null }
/** The selected graph point, shared so it survives moving between the two layouts. */
val LocalGraphSelection = compositionLocalOf<MutableIntState> { mutableIntStateOf(-1) }
/** True while another screen covers the graphs and hero, so they stop animating. */
val LocalCovered = compositionLocalOf { false }

/** The meter readings of the capture engine, or null when the current app is not on it (there are no real levels then). */
@Composable
fun captureMeters(): MeterSnapshot? {
    val meters by CaptureController.meters.collectAsState()
    val players by Engine.players.collectAsState()
    val app by Engine.currentApp.collectAsState()
    val system = players.firstOrNull { it.pkg == app }?.engine == EngineKind.SYSTEM
    return meters?.takeUnless { system }
}

/**
 * The graph with its axis, the meter rail when capture runs, and the row of readout and buttons beneath.
 * With no [graphHeight] the graph takes the height that is left, and by default the row stays on one line.
 */
@Composable
fun GraphPanel(graphHeight: Dp?, modifier: Modifier = Modifier, oneLine: Boolean = graphHeight == null) {
    val meters = captureMeters()
    val enabled by Engine.enabled.collectAsState()
    val profile by Engine.profile.collectAsState()
    val comparing = CompareHold.held
    DisposableEffect(Unit) { onDispose { CompareHold.set(false) } }
    Column(modifier) {
        val fill = graphHeight == null
        Row(if (fill) Modifier.weight(1f) else Modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                LiveGraph(Modifier.fillMaxWidth().then(if (graphHeight == null) Modifier.weight(1f) else Modifier.height(graphHeight)), comparing)
                FrequencyAxis()
            }
            if (meters != null) {
                if (graphHeight != null) MeterRail(meters, graphHeight)
                else BoxWithConstraints(Modifier.fillMaxHeight()) { MeterRail(meters, maxHeight - 4.dp - 16.dp * LocalDensity.current.fontScale) }
            }
        }
        ReadoutRow(meters, enabled && profile.isEffective(Toggle.EQ), enabled, comparing, oneLine = oneLine) { CompareHold.set(it) }
    }
}

@Composable
private fun FrequencyAxis() {
    val a = LocalAccent.current
    val labels = remember { listOf(20f to "20", 100f to "100", 1000f to "1k", 10000f to "10k", 20000f to "20k") }
    Layout({ labels.forEach { Text(it.second, color = a.muted, fontSize = 11.sp, maxLines = 1) } }, Modifier.fillMaxWidth().padding(top = 4.dp)) { m, c ->
        val p = m.map { it.measure(c.copy(minWidth = 0)) }
        layout(c.maxWidth, p.maxOf { it.height }) {
            // placed from the right, so that labels never run into the next one
            var limit = c.maxWidth
            for (i in p.indices.reversed()) {
                val t = p[i]
                val x = (GraphMath.xFraction(labels[i].first) * c.maxWidth - t.width / 2f).roundToInt()
                val at = x.coerceIn(0, maxOf(0, limit - t.width))
                t.place(at, 0)
                limit = at - 4.dp.roundToPx()
            }
        }
    }
}

/** The curve, the spectrum and the ten points. No text is drawn over it. */
@Composable
private fun LiveGraph(modifier: Modifier, comparing: Boolean) {
    val capture = captureMeters() != null
    val a = LocalAccent.current
    val view = LocalView.current
    val ui by Engine.ui.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val profile by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val auto by Engine.autoEq.collectAsState()
    val ddc by Engine.ddc.collectAsState()
    val caps by Engine.caps.collectAsState()
    val selection = LocalGraphSelection.current

    val data = remember(profile, route, auto, ddc, caps) {
        CurveModel.build(EffectPlan.build(profile, DeviceCaps.current(), route.cls, route.kind, auto?.profile, ddc))
    }
    // the capture engine also applies the preamp trim
    val trim = if (capture) profile.capture.trim else 0f
    val live = enabled && !comparing
    val total = remember(data, live, trim) { if (live) FloatArray(Grid.N) { data.total[it] + trim } else FloatArray(Grid.N) }
    val editable = live && profile.isEffective(Toggle.EQ)
    var heldRange by remember { mutableStateOf<Float?>(null) }
    val range = heldRange ?: GraphMath.range(total)
    val cfg = profile.fx.parametric
    val para = cfg.on
    val points = if (para) emptyList() else GraphMath.points(profile.tone.gains)
    val curves = remember(total, cfg, live, profile.switches) { ParaCurves.of(total, cfg, live && profile.switches.eqOn) }
    val marks = if (para) cfg.bands.map { it.freq to curves.at(it.freq, it.channel) } else emptyList()
    val paraNow by rememberUpdatedState(marks)
    val now by rememberUpdatedState(Triple(total, points, editable))
    val rangeNow by rememberUpdatedState(range)
    val spectrum = spectrumConsumer(ui.spectrumStyle != UiSettings.SPECTRUM_OFF)

    fun setGain(i: Int, g: Float) = Engine.updateProfile { p ->
        p.copy(tone = p.tone.copy(shape = EqShape.CUSTOM, gains = p.tone.gains.toMutableList().also { it[i] = g }))
    }

    // gamepad: A starts point editing, the directions then move between points and change gain, B leaves
    var editing by remember { mutableStateOf(false) }
    if (!editable) editing = false
    BackHandler(editing) { editing = false }

    BoxWithConstraints(
        modifier
            .semantics { contentDescription = "Frequency graph" + (data.virtLabel?.let { ", $it" } ?: "") + (data.reverb?.let { ", reverb on" } ?: "") }
            .onFocusChanged { if (!it.isFocused) editing = false }
            .onPreviewKeyEvent { e ->
                val code = e.nativeKeyEvent.keyCode
                val cmd = if (para) GamepadKeys.parametric(editing, code) else GamepadKeys.graph(editing, code)
                if (cmd == GraphKey.PASS || !editable) return@onPreviewKeyEvent false
                val down = e.type == KeyEventType.KeyDown
                val count = if (para) Peq.bands.size else EqMath.FREQS.size
                val i = selection.intValue.coerceIn(0, maxOf(0, count - 1))
                fun nudge(d: Float) {
                    if (!down) Engine.endGesture()
                    else if (para) Peq.update(i) { it.copy(gainDb = it.gainDb + d) }
                    else setGain(i, (Engine.profile.value.tone.gains[i] + d).coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB))
                }
                fun shape(f: (PeqBand) -> PeqBand) { if (down) Peq.update(i, f) else Engine.endGesture() }
                when (cmd) {
                    // entering and leaving act on release, so one press does one thing
                    GraphKey.ENTER -> if (!down) {
                        selection.intValue = if (para && count == 0) Peq.add(1000f, 0f) else i
                        editing = true
                    }
                    GraphKey.LEAVE -> if (!down) editing = false
                    GraphKey.PREV_POINT -> if (down) selection.intValue = (i - 1).coerceAtLeast(0)
                    // parametric points are in no particular order, so stepping goes round
                    GraphKey.NEXT_POINT -> if (down && count > 0) selection.intValue = if (para) (i + 1) % count else (i + 1).coerceAtMost(count - 1)
                    GraphKey.GAIN_UP -> nudge(GamepadKeys.GAIN_STEP)
                    GraphKey.GAIN_DOWN -> nudge(-GamepadKeys.GAIN_STEP)
                    GraphKey.FREQ_UP -> shape { it.copy(freq = it.freq * SEMITONE) }
                    GraphKey.FREQ_DOWN -> shape { it.copy(freq = it.freq / SEMITONE) }
                    GraphKey.WIDER -> shape { it.copy(q = it.q / 1.2f) }
                    GraphKey.NARROWER -> shape { it.copy(q = it.q * 1.2f) }
                    else -> {}
                }
                true
            }
            .focusable(),
    ) {
        val wDp = maxWidth; val hDp = maxHeight
        val paths = remember { GraphPaths() }
        Canvas(
            Modifier.fillMaxSize().pointerInput(para) {
                if (para) {
                    parametricGestures(selection, view, { Triple(paraNow, rangeNow, now.third) }) { heldRange = it }
                    return@pointerInput
                }
                var lastTapAt = 0L; var lastTap = -1
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val (resp, pts, canEdit) = now
                    if (!canEdit) return@awaitEachGesture
                    val r = rangeNow
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    val xs = FloatArray(pts.size) { GraphMath.xFraction(pts[it].freq) * w }
                    val ys = FloatArray(pts.size) { GraphMath.yFraction(GraphMath.responseAt(resp, pts[it].freq), r) * h }
                    val i = GraphMath.hit(xs, ys, down.position.x, down.position.y, 22.dp.toPx())
                    if (i < 0) return@awaitEachGesture
                    down.consume()
                    selection.intValue = i
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val startGain = pts[i].gainDb
                    val startDb = GraphMath.dbAt(down.position.y / h, r)
                    var gain = startGain
                    var dragged = false
                    heldRange = r
                    try {
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { ch.consume(); break }
                            ch.consume()
                            if (!dragged && abs(ch.position.y - down.position.y) < 3.dp.toPx()) continue
                            dragged = true
                            val g = GraphMath.dragGain(startGain, startDb, GraphMath.dbAt(ch.position.y / h, r))
                            if (g != gain) {
                                if (g == 0f || g * gain < 0f) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                gain = g
                                setGain(i, g)
                            }
                        }
                    } finally {
                        heldRange = null
                        if (dragged) Engine.endGesture()
                    }
                    if (!dragged) {
                        if (lastTap == i && down.uptimeMillis - lastTapAt < viewConfiguration.doubleTapTimeoutMillis) {
                            setGain(i, 0f); Engine.endGesture()
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            lastTap = -1
                        } else { lastTap = i; lastTapAt = down.uptimeMillis }
                    }
                }
            },
        ) {
            val w = size.width; val h = size.height
            fun y(db: Float) = GraphMath.yFraction(db.coerceIn(-range, range), range) * h
            listOf(-10f, 0f, 10f).forEach { g -> drawLine(a.outline.copy(alpha = .45f), Offset(0f, y(g)), Offset(w, y(g)), 1.dp.toPx()) }
            // reverb: tail damping tints the top end
            data.reverb?.takeIf { live && it.hfDamp > 0f }?.let { rv ->
                val x0 = GraphMath.xFraction(2000f) * w
                drawRect(Brush.horizontalGradient(listOf(a.primary.copy(alpha = 0f), a.primary.copy(alpha = .05f + .17f * rv.hfDamp)), x0, w), Offset(x0, 0f), Size(w - x0, h))
            }
            val over = ui.spectrumOver
            if (!over) drawSpectrum(spectrum, ui, paths, a.primary.copy(alpha = .3f))

            fun trace(path: Path, at: (Float) -> Float) = path.apply {
                reset()
                var x = 0f
                val step = 3.dp.toPx()
                while (true) {
                    val yy = y(at(GraphMath.freqAt(x / w)))
                    if (x == 0f) moveTo(x, yy) else lineTo(x, yy)
                    if (x >= w) break
                    x = minOf(w, x + step)
                }
            }
            val curve = trace(paths.curve) { if (para) curves.left(it) else GraphMath.responseAt(total, it) }
            val rightColour = androidx.compose.ui.graphics.lerp(a.primary, a.text, .6f)
            // reverb wet halo: a soft wide band around the curve, thicker with more wet and longer decay
            data.reverb?.takeIf { live && it.halo > .02f }?.let { rv ->
                drawPath(curve, a.primary.copy(alpha = .13f), style = Stroke((4 + 22 * rv.halo).dp.toPx(), cap = StrokeCap.Round))
            }
            val area = paths.area.apply { reset(); addPath(curve); lineTo(w, y(0f)); lineTo(0f, y(0f)); close() }
            drawPath(area, a.primary.copy(alpha = .13f))
            drawPath(curve, a.primary, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (para && curves.stereo) drawPath(trace(paths.right) { curves.right(it) }, rightColour,
                style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()))))
            if (para && live) {
                val dim = if (editable) 1f else .4f
                if (editing) marks.getOrNull(selection.intValue)?.let { m ->
                    val x = GraphMath.xFraction(m.first) * w
                    drawLine(a.primary, Offset(x, 0f), Offset(x, h), 2.dp.toPx())
                }
                marks.forEachIndexed { i, m ->
                    val sel = i == selection.intValue
                    val at = Offset(GraphMath.xFraction(m.first) * w, y(m.second))
                    val colour = if (cfg.bands[i].channel == PeqChannel.RIGHT) rightColour else a.primary
                    val rad = (if (sel) 10 else 7).dp.toPx()
                    drawCircle(if (sel) a.text else a.bg, rad, at, alpha = dim)
                    drawCircle(colour, rad, at, alpha = dim, style = Stroke(2.5.dp.toPx()))
                }
            }
            if (editing) points.getOrNull(selection.intValue)?.let { p ->
                val x = GraphMath.xFraction(p.freq) * w
                drawLine(a.primary, Offset(x, 0f), Offset(x, h), 2.dp.toPx())
            }
            if (live) points.forEach { p ->
                val sel = p.index == selection.intValue
                val at = Offset(GraphMath.xFraction(p.freq) * w, y(GraphMath.responseAt(total, p.freq)))
                val rad = (if (sel) 10 else 7).dp.toPx()
                val dim = if (editable) 1f else .4f
                drawCircle(if (sel) a.text else a.bg, rad, at, alpha = dim)
                drawCircle(a.primary, rad, at, alpha = dim, style = Stroke(2.5.dp.toPx()))
            }
            if (over) drawSpectrum(spectrum, ui, paths, a.text.copy(alpha = .42f))
        }
        if (editable && para) marks.forEachIndexed { i, m ->
            val b = cfg.bands[i]
            val x = wDp * GraphMath.xFraction(m.first)
            val y = hDp * GraphMath.yFraction(m.second.coerceIn(-range, range), range)
            Box(
                Modifier.absoluteOffset(x - 22.dp, y - 22.dp).size(44.dp).semantics {
                    contentDescription = "Point ${i + 1}, ${b.type.label} at ${Peq.freqText(b.freq)}, ${b.channel.label}"
                    stateDescription = Fmt.db1(b.gainDb)
                    progressBarRangeInfo = ProgressBarRangeInfo(b.gainDb, -PeqBand.GAIN_MAX..PeqBand.GAIN_MAX, 59)
                    setProgress { v -> selection.intValue = i; Peq.update(i) { it.copy(gainDb = v) }; Engine.endGesture(); true }
                },
            )
        }
        // one adjustable accessibility node per point
        if (editable) points.forEach { p ->
            val x = wDp * GraphMath.xFraction(p.freq)
            val y = hDp * GraphMath.yFraction(GraphMath.responseAt(total, p.freq).coerceIn(-range, range), range)
            Box(
                Modifier.absoluteOffset(x - 22.dp, y - 22.dp).size(44.dp).semantics {
                    contentDescription = "${EqMath.LABELS[p.index]} hertz band"
                    stateDescription = Fmt.db1(p.gainDb)
                    progressBarRangeInfo = ProgressBarRangeInfo(p.gainDb, -EqMath.MAX_DB..EqMath.MAX_DB, 47)
                    setProgress { v -> selection.intValue = p.index; setGain(p.index, EqMath.clampGain(v)); Engine.endGesture(); true }
                },
            )
        }
    }
}

private class GraphPaths {
    val curve = Path()
    val area = Path()
    val spectrum = Path()
    val right = Path()
}

private val SEMITONE = Math.pow(2.0, 1.0 / 12).toFloat()

/** The curve of each channel: everything else from the plan, plus the exact response of the parametric filters. */
private class ParaCurves(private val base: FloatArray, private val l: List<DoubleArray>, private val r: List<DoubleArray>, val stereo: Boolean) {
    private fun of(k: List<DoubleArray>, f: Float) = k.fold(GraphMath.responseAt(base, f)) { s, c -> s + Biquad.magDb(c, f) }
    fun left(f: Float) = of(l, f)
    fun right(f: Float) = of(r, f)
    fun at(f: Float, c: PeqChannel) = when (c) { PeqChannel.LEFT -> left(f); PeqChannel.RIGHT -> right(f); PeqChannel.BOTH -> (left(f) + right(f)) / 2 }

    companion object {
        /** [total] already holds the sampled average of the parametric layer when [on]. */
        fun of(total: FloatArray, c: ParametricConfig, on: Boolean): ParaCurves {
            if (!c.on || !on) return ParaCurves(total, emptyList(), emptyList(), false)
            val layer = Parametric.toGrid(c)
            val l = Parametric.active(c, true); val r = Parametric.active(c, false)
            return ParaCurves(FloatArray(total.size) { total[it] - layer[it] }, l.map { Parametric.coeffs(it) }, r.map { Parametric.coeffs(it) }, l != r)
        }
    }
}

/**
 * Parametric points: drag sideways for frequency and up or down for gain, two fingers for width, long-press
 * empty space to add one, double tap to zero its gain. [state] gives the point positions, the range and whether editing is allowed.
 */
private suspend fun PointerInputScope.parametricGestures(
    selection: MutableIntState, view: android.view.View, state: () -> Triple<List<Pair<Float, Float>>, Float, Boolean>, hold: (Float?) -> Unit,
) {
    var lastTapAt = 0L; var lastTap = -1
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val (marks, r, canEdit) = state()
        if (!canEdit) return@awaitEachGesture
        val w = size.width.toFloat(); val h = size.height.toFloat()
        val xs = FloatArray(marks.size) { GraphMath.xFraction(marks[it].first) * w }
        val ys = FloatArray(marks.size) { GraphMath.yFraction(marks[it].second.coerceIn(-r, r), r) * h }
        val slop = viewConfiguration.touchSlop / 2
        var i = GraphMath.hit(xs, ys, down.position.x, down.position.y, 22.dp.toPx())
        var pinch = false
        if (i < 0) {
            // only a long press or a second finger does anything here
            val cancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } >= 2) { pinch = true; break }
                    val ch = e.changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop) break
                }
                true
            }
            if (cancelled == null) {
                i = Peq.add(GraphMath.freqAt(down.position.x / w), GraphMath.dbAt(down.position.y / h, r))
                if (i < 0) return@awaitEachGesture
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                selection.intValue = i
                Engine.endGesture()
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                return@awaitEachGesture
            }
            if (!pinch) return@awaitEachGesture
            i = selection.intValue
        } else {
            down.consume()
            selection.intValue = i
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        val start = Peq.bands.getOrNull(i) ?: return@awaitEachGesture
        val startDb = GraphMath.dbAt(down.position.y / h, r)
        var span = 0f
        var dragged = false
        hold(r)
        try {
            while (true) {
                val e = awaitPointerEvent()
                val fingers = e.changes.filter { it.pressed }
                e.changes.forEach { it.consume() }
                if (fingers.isEmpty()) break
                if (fingers.size >= 2) {
                    val d = (fingers[0].position - fingers[1].position).getDistance().coerceAtLeast(1f)
                    if (span == 0f) span = d * (Peq.bands.getOrNull(i)?.q ?: 1f)
                    // spreading the fingers widens the filter
                    else Peq.update(i) { it.copy(q = span / d) }
                    pinch = true; dragged = true
                    continue
                }
                // after a pinch the remaining finger must not move the point
                if (pinch) continue
                val ch = fingers.firstOrNull { it.id == down.id } ?: continue
                if (!dragged && (ch.position - down.position).getDistance() < slop) continue
                dragged = true
                val x = (xs.getOrElse(i) { down.position.x } + ch.position.x - down.position.x) / w
                Peq.update(i) {
                    it.copy(
                        freq = GraphMath.freqAt(x.coerceIn(0f, 1f)),
                        gainDb = if (start.type.usesGain) start.gainDb + GraphMath.dbAt(ch.position.y / h, r) - startDb else start.gainDb,
                    )
                }
            }
        } finally {
            hold(null)
            if (dragged) Engine.endGesture()
        }
        if (!dragged) {
            if (lastTap == i && down.uptimeMillis - lastTapAt < viewConfiguration.doubleTapTimeoutMillis) {
                Peq.update(i) { it.copy(gainDb = 0f) }; Engine.endGesture()
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                lastTap = -1
            } else { lastTap = i; lastTapAt = down.uptimeMillis }
        }
    }
}

/** The curve alone, for the collapsed dock. */
@Composable
fun MiniCurve(modifier: Modifier) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val auto by Engine.autoEq.collectAsState()
    val ddc by Engine.ddc.collectAsState()
    val caps by Engine.caps.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val total = remember(profile, route, auto, ddc, caps, enabled) {
        if (enabled) CurveModel.build(EffectPlan.build(profile, DeviceCaps.current(), route.cls, route.kind, auto?.profile, ddc)).total else FloatArray(Grid.N)
    }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val range = GraphMath.range(total)
        val path = Path()
        var x = 0f
        while (true) {
            val y = GraphMath.yFraction(GraphMath.responseAt(total, GraphMath.freqAt(x / w)).coerceIn(-range, range), range) * h
            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            if (x >= w) break
            x = minOf(w, x + 4.dp.toPx())
        }
        drawPath(path, a.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawSpectrum(s: SpectrumFeed, ui: UiSettings, paths: GraphPaths, colour: androidx.compose.ui.graphics.Color) {
    s.tick
    if (ui.spectrumStyle == UiSettings.SPECTRUM_OFF) return
    val level = s.smoother.level
    val w = size.width; val h = size.height
    val bw = w / level.size
    val gap = 1.dp.toPx()
    fun top(v: Float) = h - v * h * .92f
    if (ui.spectrumStyle == 0) {
        for (i in level.indices) {
            if (level[i] <= 0f) continue
            drawRoundRect(colour, Offset(i * bw + gap / 2, top(level[i])), Size((bw - gap).coerceAtLeast(1f), h - top(level[i])), CornerRadius(2.dp.toPx()))
        }
    } else {
        val path = paths.spectrum
        path.reset()
        if (ui.spectrumStyle == 1) { path.moveTo(0f, h); path.lineTo(0f, top(level[0])) } else path.moveTo(0f, top(level[0]))
        path.lineTo(bw / 2, top(level[0]))
        for (i in 0 until level.size - 1) {
            val x = i * bw + bw / 2
            path.quadraticTo(x, top(level[i]), x + bw / 2, (top(level[i]) + top(level[i + 1])) / 2)
        }
        path.lineTo(w, top(level[level.size - 1]))
        if (ui.spectrumStyle == 1) {
            path.lineTo(w, h); path.close()
            drawPath(path, colour)
        } else drawPath(path, colour.copy(alpha = .7f), style = Stroke(1.5.dp.toPx()))
    }
    if (ui.peakHold) for (i in level.indices) {
        val p = s.smoother.peak[i]
        if (p > .01f) drawRect(colour.copy(alpha = .75f), Offset(i * bw + gap / 2, top(p) - 3.dp.toPx()), Size((bw - gap).coerceAtLeast(1f), 2.dp.toPx()))
    }
}

private const val NOTICE_MS = 8000L

/** Frequency and gain of the selected point, Lower preamp when over (then what it did, with Undo), and the compare button. */
@Composable
private fun ReadoutRow(meters: MeterSnapshot?, editable: Boolean, enabled: Boolean, comparing: Boolean, oneLine: Boolean, onCompare: (Boolean) -> Unit) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val selection = LocalGraphSelection.current
    val excess = meters?.excessDb ?: 0f
    val para = profile.fx.parametric.on
    // frequency and gain of the selected point
    val picked: Pair<String, String>? = selection.intValue.let { i ->
        if (!enabled || comparing || !editable) null
        else if (para) profile.fx.parametric.bands.getOrNull(i)?.let { b -> Peq.freqText(b.freq) to (if (b.type.usesGain) Fmt.db1(b.gainDb) else b.type.label) }
        else if (i in EqMath.FREQS.indices) EqMath.FREQS[i].let { f -> (if (f < 1000f) "${f.toInt()} Hz" else "${(f / 1000f).toInt()} kHz") to Fmt.db1(profile.tone.gains[i]) }
        else null
    }
    val idleText = if (para && profile.fx.parametric.bands.isEmpty()) "Long-press to add" else "Drag a point"

    // what "Lower preamp" just did, with a way back; afterwards the level stays readable here while it is on
    var before by remember { mutableStateOf<CaptureFx?>(null) }
    var loweredAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(loweredAt) { if (before != null) { delay(NOTICE_MS); before = null } }
    val pre = if (meters != null) profile.capture.trim else 0f
    val notice = before != null && pre < 0f
    val openPreamp = LocalOpenPreamp.current
    val preamp: @Composable (Modifier) -> Unit = { m ->
        Box(m.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Open Preamp", onClick = openPreamp), contentAlignment = Alignment.CenterStart) {
            Text("Preamp ${Fmt.db1(pre)}", color = a.primary, fontSize = if (oneLine) 13.sp else 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        }
    }
    val text: @Composable (Modifier) -> Unit = { m ->
        if (notice) Text(
            if (oneLine) "Preamp now\n${Fmt.db1(pre)}" else "Preamp lowered to ${Fmt.db1(pre)}", color = a.primary, fontSize = if (oneLine) 13.sp else 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
            modifier = m.semantics { liveRegion = LiveRegionMode.Polite },
        ) else if (picked == null && pre < 0f && enabled && !comparing) preamp(m)
        else if (picked != null) Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(picked.first, color = a.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(picked.second, color = a.muted, fontSize = 14.sp, maxLines = 1)
        } else Text(
            when { !enabled -> "Tone is off"; comparing -> "Original"; !editable -> "EQ is off"; else -> idleText },
            color = a.muted, fontSize = if (oneLine) 13.sp else 14.sp, lineHeight = if (oneLine) 16.sp else TextUnit.Unspecified, modifier = m,
        )
    }
    val buttons: @Composable (Modifier, Boolean) -> Unit = { m, short ->
        if (excess > 0f) Box(
            m.heightIn(min = if (oneLine) 48.dp else 44.dp).clip(RoundedCornerShape(22.dp)).background(a.hot)
                .clickable(role = Role.Button) {
                    if (before == null) before = profile.capture
                    loweredAt = SystemClock.uptimeMillis()
                    Engine.updateProfile { p -> p.copy(capture = p.capture.lowered(excess)) }
                    CaptureController.resetMeters()
                }.padding(horizontal = 8.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Text(if (short) "Preamp ↓" else "Lower preamp", color = a.onHot, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1) }
        else if (notice) Box(
            m.heightIn(min = if (oneLine) 48.dp else 44.dp).clip(RoundedCornerShape(22.dp)).background(a.surfaceHigh)
                .clickable(role = Role.Button, onClickLabel = "Undo lowering the preamp") {
                    // it takes the place of the button just pressed, so a double tap must not undo at once
                    val old = before
                    if (old != null && SystemClock.uptimeMillis() - loweredAt > 600) {
                        Engine.updateProfile { p -> p.copy(capture = p.capture.copy(trimDb = old.trimDb, trimOn = old.trimOn)) }
                        CaptureController.resetMeters()
                        before = null
                    }
                }.padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Undo", color = a.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        ComparePill(comparing, onCompare, if (short) "Original" else "Hold: original", if (oneLine) m.heightIn(min = 48.dp) else m)
    }
    val settings = LocalOpenSettings.current
    // the graph's look is set in Settings; this goes straight there
    val look: @Composable () -> Unit = {
        Box(Modifier.size(width = 36.dp, height = 44.dp).clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = settings).semantics { contentDescription = "Graph settings" }, contentAlignment = Alignment.Center) {
            SvgIcon(Icons24.SETTINGS, a.muted, size = 18.dp)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = if (oneLine) 2.dp else 8.dp)) {
        val font = LocalDensity.current.fontScale
        val room = maxWidth
        if (oneLine) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (picked != null && !notice) Column(Modifier.weight(1f)) {
                Text(picked.first, color = a.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(picked.second, color = a.muted, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1)
            } else text(Modifier.weight(1f))
            // the settings shortcut gives way first where the row is narrow
            val shortcut = room >= 270.dp * font
            val tight = (if (excess > 0f) 340.dp else if (notice) 290.dp else 220.dp) + (if (shortcut) 44.dp else 0.dp)
            buttons(Modifier, room < tight * font)
            if (shortcut) look()
        } else if (maxWidth >= 400.dp * font) Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            text(Modifier.weight(1f))
            if (picked != null && pre < 0f && !notice && room >= 520.dp * font) preamp(Modifier)
            buttons(Modifier, false); look()
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (picked != null && pre < 0f && !notice) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { text(Modifier.weight(1f)); preamp(Modifier) }
            else text(Modifier)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { buttons(Modifier.weight(1f), room < 320.dp * font); look() }
        }
    }
}

@Composable
private fun ComparePill(held: Boolean, onCompare: (Boolean) -> Unit, label: String, modifier: Modifier) {
    val a = LocalAccent.current
    val set by rememberUpdatedState(onCompare)
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (held) a.primary else a.surfaceHigh)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    set(true)
                    try { tryAwaitRelease() } finally { set(false) }
                })
            }
            // with a D-pad the pill is held with A
            .onFocusChanged { if (!it.isFocused) set(false) }
            .onKeyEvent { e -> if (GamepadKeys.graph(false, e.nativeKeyEvent.keyCode) != GraphKey.ENTER) false else { set(e.type == KeyEventType.KeyDown); true } }
            .focusable()
            // a screen reader cannot hold, so its activation switches between the two
            .semantics { role = Role.Button; stateDescription = if (held) "Original" else "Processed"; onClick("Compare with the original") { set(!held); true } }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (held) a.onPrimary else a.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1) }
}
