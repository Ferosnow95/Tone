package app.spaceeq.ui

import android.view.HapticFeedbackConstants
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
    val trim = if (capture) profile.capture.trimDb else 0f
    val live = enabled && !comparing
    val total = remember(data, live, trim) { if (live) FloatArray(Grid.N) { data.total[it] + trim } else FloatArray(Grid.N) }
    val editable = live && profile.isEffective(Toggle.EQ)
    var heldRange by remember { mutableStateOf<Float?>(null) }
    val range = heldRange ?: GraphMath.range(total)
    val points = GraphMath.points(profile.tone.gains)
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
                val cmd = GamepadKeys.graph(editing, e.nativeKeyEvent.keyCode)
                if (cmd == GraphKey.PASS || !editable) return@onPreviewKeyEvent false
                val down = e.type == KeyEventType.KeyDown
                val i = selection.intValue.coerceIn(0, EqMath.FREQS.size - 1)
                fun nudge(d: Float) {
                    if (down) setGain(i, (Engine.profile.value.tone.gains[i] + d).coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB)) else Engine.endGesture()
                }
                when (cmd) {
                    // entering and leaving act on release, so one press does one thing
                    GraphKey.ENTER -> if (!down) { selection.intValue = i; editing = true }
                    GraphKey.LEAVE -> if (!down) editing = false
                    GraphKey.PREV_POINT -> if (down) selection.intValue = (i - 1).coerceAtLeast(0)
                    GraphKey.NEXT_POINT -> if (down) selection.intValue = (i + 1).coerceAtMost(EqMath.FREQS.size - 1)
                    GraphKey.GAIN_UP -> nudge(GamepadKeys.GAIN_STEP)
                    GraphKey.GAIN_DOWN -> nudge(-GamepadKeys.GAIN_STEP)
                    else -> {}
                }
                true
            }
            .focusable(),
    ) {
        val wDp = maxWidth; val hDp = maxHeight
        val paths = remember { GraphPaths() }
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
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

            val curve = paths.curve.apply {
                reset()
                var x = 0f
                val step = 3.dp.toPx()
                while (true) {
                    val yy = y(GraphMath.responseAt(total, GraphMath.freqAt(x / w)))
                    if (x == 0f) moveTo(x, yy) else lineTo(x, yy)
                    if (x >= w) break
                    x = minOf(w, x + step)
                }
            }
            // reverb wet halo: a soft wide band around the curve, thicker with more wet and longer decay
            data.reverb?.takeIf { live && it.halo > .02f }?.let { rv ->
                drawPath(curve, a.primary.copy(alpha = .13f), style = Stroke((4 + 22 * rv.halo).dp.toPx(), cap = StrokeCap.Round))
            }
            val area = paths.area.apply { reset(); addPath(curve); lineTo(w, y(0f)); lineTo(0f, y(0f)); close() }
            drawPath(area, a.primary.copy(alpha = .13f))
            drawPath(curve, a.primary, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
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

/** Frequency and gain of the selected point, Lower preamp when over, and the compare button. */
@Composable
private fun ReadoutRow(meters: MeterSnapshot?, editable: Boolean, enabled: Boolean, comparing: Boolean, oneLine: Boolean, onCompare: (Boolean) -> Unit) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val selection = LocalGraphSelection.current
    val excess = meters?.excessDb ?: 0f

    val text: @Composable (Modifier) -> Unit = { m ->
        val i = selection.intValue
        if (enabled && !comparing && editable && i in EqMath.FREQS.indices) {
            val f = EqMath.FREQS[i]
            Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (f < 1000f) "${f.toInt()} Hz" else "${(f / 1000f).toInt()} kHz", color = a.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(Fmt.db1(profile.tone.gains[i]), color = a.muted, fontSize = 14.sp, maxLines = 1)
            }
        } else Text(
            when { !enabled -> "Tone is off"; comparing -> "Original"; !editable -> "EQ is off"; else -> "Drag a point" },
            color = a.muted, fontSize = if (oneLine) 13.sp else 14.sp, lineHeight = if (oneLine) 16.sp else TextUnit.Unspecified, modifier = m,
        )
    }
    val buttons: @Composable (Modifier, Boolean) -> Unit = { m, short ->
        if (excess > 0f) Box(
            m.heightIn(min = if (oneLine) 48.dp else 44.dp).clip(RoundedCornerShape(22.dp)).background(a.hot)
                .clickable(role = Role.Button) {
                    Engine.updateProfile { p -> p.copy(capture = p.capture.copy(trimDb = (p.capture.trimDb - excess - .1f).coerceAtLeast(-30f))) }
                    CaptureController.resetMeters()
                }.padding(horizontal = 8.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Text(if (short) "Preamp ↓" else "Lower preamp", color = a.onHot, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1) }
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
            val i = selection.intValue
            if (enabled && !comparing && editable && i in EqMath.FREQS.indices) Column(Modifier.weight(1f)) {
                val f = EqMath.FREQS[i]
                Text(if (f < 1000f) "${f.toInt()} Hz" else "${(f / 1000f).toInt()} kHz", color = a.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(Fmt.db1(profile.tone.gains[i]), color = a.muted, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1)
            } else text(Modifier.weight(1f))
            // the settings shortcut gives way first where the row is narrow
            val shortcut = room >= 270.dp * font
            val tight = (if (excess > 0f) 340.dp else 220.dp) + (if (shortcut) 44.dp else 0.dp)
            buttons(Modifier, room < tight * font)
            if (shortcut) look()
        } else if (maxWidth >= 400.dp * font) Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            text(Modifier.weight(1f)); buttons(Modifier, false); look()
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            text(Modifier)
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
