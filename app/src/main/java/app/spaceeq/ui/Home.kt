package app.spaceeq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.capture.CaptureController
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.Engine
import app.spaceeq.core.EqMath
import app.spaceeq.core.PlayerState
import app.spaceeq.core.Profile
import app.spaceeq.core.ReverbMath
import app.spaceeq.core.SPACE_PRESETS
import app.spaceeq.core.VirtMode
import app.spaceeq.core.Toggle
import androidx.compose.ui.draw.alpha
import kotlin.math.exp

object Fmt {
    fun sec(ms: Int) = "%.1f s".format(ms / 1000f)
    fun db(v: Float) = (if (v > 0) "+" else if (v < 0) "−" else "") + "%.0f dB".format(kotlin.math.abs(v))
    fun db1(v: Float) = (if (v > 0) "+" else if (v < 0) "−" else "") + "%.1f dB".format(kotlin.math.abs(v))
    fun pct(f: Float) = "${(f * 100).toInt()}%"
}

@Composable
fun HomeScreen(onOpen: (Int) -> Unit, headerChip: String, pane: Boolean = false) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val players by Engine.players.collectAsState()
    val conflicts by Engine.conflicts.collectAsState()
    val playing by Engine.playing.collectAsState()
    val processed = players.firstOrNull { it.state == PlayerState.PROCESSED }
    val conflict = conflicts.firstOrNull()
    val pillText = when {
        !enabled -> "Tone is off · tap to turn on"
        conflict != null -> "Blocked by ${conflict.holderPkg.substringAfterLast('.')}"
        processed != null -> "Processing · ${processed.label} · ${processed.engine.label}"
        playing -> "On · attaching…"
        else -> "On · waiting for audio"
    }
    val ui by Engine.ui.collectAsState()
    val capture by CaptureController.state.collectAsState()
    val title = "${profile.styleLabel ?: profile.space.presetLabel} · ${profile.space.amount}%"

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val mw = maxWidth; val mh = maxHeight
        val wide = mw >= 600.dp && !pane
        val hero: @Composable (Modifier, Dp) -> Unit = { m, size ->
            Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                SpaceDial(size, profile.space.amount, title, ui, enabled && processed != null, { v -> Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = v)) } })
                Text(title, color = a.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("Touch the shape to turn it", color = a.muted, fontSize = 14.sp)
            }
        }
        val controls: @Composable (Modifier) -> Unit = { m ->
            // the meters need room of their own, so the column scrolls while they show
            val stack = pane || capture.running
            Column(if (stack) m.verticalScroll(androidx.compose.foundation.rememberScrollState()) else m) {
                Pill(pillText, on = enabled, warn = conflict != null) { Engine.setEnabled(!enabled) }
                Spacer(Modifier.height(12.dp))
                if (enabled && (processed != null || capture.running)) CompareButton()
                if (capture.running) MeterCard()
                ChipFlow(Modifier.padding(horizontal = 16.dp)) {
                    SPACE_PRESETS.forEach { p -> PresetChip(p.label, profile.space.presetId == p.id) { Engine.updateProfile { it.copy(space = it.space.withPreset(p)) } } }
                }
                Tiles(profile, (if (stack) Modifier else Modifier.weight(1f)).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (stack) 24.dp + navClearance() else if (wide) 100.dp else 102.dp), onOpen, pane)
            }
        }
        if (wide) {
            Column(Modifier.fillMaxSize()) {
                HomeHeader(headerChip)
                Row(Modifier.fillMaxSize()) {
                    hero(Modifier.weight(1f).fillMaxHeight(), minOf(mw / 2 - 16.dp, mh - 190.dp) * ui.size)
                    controls(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, end = 8.dp))
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                HomeHeader(headerChip)
                hero(Modifier.fillMaxWidth(), minOf(mw - 16.dp, mh * .48f) * ui.size)
                Spacer(Modifier.height(10.dp))
                controls(Modifier.weight(1f))
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun HomeHeader(chip: String) {
    val a = LocalAccent.current
    val st = rememberDebugState()
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Tone", color = a.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.combinedClickable(onLongClick = { st.menu = true }, onClick = {}))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AppChip(chip)
            val open = LocalOpenSettings.current
            Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(role = Role.Button, onClick = open).semantics { contentDescription = "Settings" }, contentAlignment = Alignment.Center) {
                SvgIcon(Icons24.SETTINGS, a.text, size = 22.dp)
            }
            Box { OverflowButton(st); DebugMenu(st) }
        }
    }
}

@Composable
private fun Pill(text: String, on: Boolean, warn: Boolean, onClick: () -> Unit) {
    val a = LocalAccent.current
    val bg = if (warn) Accents.WARNING.primary else if (on) a.primary else a.surfaceHigh
    val fg = if (warn) Accents.WARNING.onPrimary else if (on) a.onPrimary else a.text
    androidx.compose.foundation.layout.Box(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp)).background(bg)
            .clickable(role = Role.Switch, onClick = onClick).semantics { stateDescription = if (on) "On" else "Off" },
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Tiles(p: Profile, modifier: Modifier, onOpen: (Int) -> Unit, stacked: Boolean = false) {
    val s = p.space
    val rp = ReverbMath.toParams(s.controls, s.amount / 100f)
    val virtName = when (s.virtMode) { VirtMode.AUTO -> if (Engine.route.value.cls == app.spaceeq.core.DeviceClass.HEADPHONES) "Binaural" else "Transaural"; VirtMode.HEADPHONES -> "Binaural"; VirtMode.SPEAKER -> "Transaural"; VirtMode.OFF -> "Off" }
    val maxG = p.tone.gains.max()
    val rOn = p.isEffective(Toggle.REVERB); val vOn = p.isEffective(Toggle.VIRTUALIZER); val eOn = p.isEffective(Toggle.EQ)
    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> Tile("Reverb", s.room.label, if (rOn) "${Fmt.sec(rp.decayMs)} · wet ${Fmt.db(rp.reverbMb / 100f)}" else "Off", rOn, m, { onOpen(1) }, { Engine.setToggle(Toggle.REVERB, !p.switches.reverb) }, !stacked) { ReverbArt(s.controls.decay, s.controls.wet * s.amount / 100f) } },
        { m -> Tile("Virtualizer", virtName, if (!vOn) "Off" else if (s.virtMode == VirtMode.OFF) "Off" else "Strength ${Fmt.pct(s.virtStrength)}", vOn, m, { onOpen(1) }, { Engine.setToggle(Toggle.VIRTUALIZER, !p.switches.virtualizer) }, !stacked) { VirtArt(if (s.virtMode == VirtMode.OFF) 0f else s.virtStrength) } },
        { m -> Tile("EQ", EqMath.shapeName(p.tone), if (eOn) "${Fmt.db(maxG)} · bass ${Fmt.db(EqMath.bassDb(p.tone.bass))}" else "Off", eOn, m, { onOpen(2) }, { Engine.setToggle(Toggle.EQ, !p.switches.eq) }, !stacked) { EqArt(p.tone.gains) } },
    )
    if (stacked) Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { tiles.forEach { it(Modifier.fillMaxWidth().heightIn(min = 104.dp)) } }
    else Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { tiles.forEach { it(Modifier.weight(1f).fillMaxHeight().heightIn(min = 172.dp)) } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Tile(label: String, name: String, detail: String, on: Boolean, modifier: Modifier, onClick: () -> Unit, onLong: () -> Unit, showArt: Boolean, art: @Composable (Modifier) -> Unit) {
    val a = LocalAccent.current
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).background(a.surface)
            .combinedClickable(role = Role.Button, onLongClickLabel = if (on) "Turn $label off" else "Turn $label on", onLongClick = onLong, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 16.dp).alpha(if (on) 1f else .42f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showArt) { art(Modifier.fillMaxWidth().height(56.dp)); Spacer(Modifier.weight(1f)) }
        Text(label, color = a.muted, fontSize = 13.sp)
        Text(name, color = a.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
        Text(detail, color = a.muted, fontSize = 12.sp)
    }
}

@Composable
private fun ReverbArt(decay: Float, wet: Float) {
    val c = LocalAccent.current.primary
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val sx = size.width / 100f; val sy = size.height / 56f
        val sw = Stroke(3f * sx, cap = StrokeCap.Round)
        drawLine(c, Offset(8 * sx, 46 * sy), Offset(8 * sx, 8 * sy), strokeWidth = 3f * sx, cap = StrokeCap.Round)
        val tau = 10f + 70f * decay
        val path = Path()
        for (i in 0..40) {
            val x = 16f + 80f * i / 40f
            val y = 50f - (40f * (.35f + .65f * wet)) * exp(-(x - 16f) / tau)
            if (i == 0) path.moveTo(x * sx, y * sy) else path.lineTo(x * sx, y * sy)
        }
        drawPath(path, c.copy(alpha = .6f), style = sw)
    }
}

@Composable
private fun VirtArt(strength: Float) {
    val c = LocalAccent.current.primary
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val cx = size.width / 2f; val cy = size.height / 2f; val u = size.height / 56f
        drawCircle(c, 8f * u, Offset(cx, cy))
        drawCircle(c.copy(alpha = .6f * (.3f + .7f * strength)), 18f * u, Offset(cx, cy), style = Stroke(2.5f * u))
        drawCircle(c.copy(alpha = .3f * (.3f + .7f * strength)), 27f * u, Offset(cx, cy), style = Stroke(2f * u))
    }
}

@Composable
private fun EqArt(gains: List<Float>) {
    val c = LocalAccent.current.primary
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val xs = FloatArray(10) { 4f + it * 92f / 9f }
        val ys = FloatArray(10) { 28f - gains[it] / 12f * 22f }
        val sx = size.width / 100f; val sy = size.height / 56f
        val path = Path().apply {
            moveTo(xs[0] * sx, ys[0] * sy)
            EqMath.catmullRom(xs, ys).forEach { cubicTo(it.c1x * sx, it.c1y * sy, it.c2x * sx, it.c2y * sy, it.x * sx, it.y * sy) }
        }
        drawPath(path, c, style = Stroke(3.5f * sx, cap = StrokeCap.Round))
    }
}
