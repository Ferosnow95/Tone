package app.spaceeq.ui

import app.spaceeq.core.LayoutKind
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.star
import app.spaceeq.core.Engine
import app.spaceeq.core.PreDelayMode
import app.spaceeq.core.Toggle
import androidx.compose.ui.draw.alpha
import app.spaceeq.core.ReverbControls
import app.spaceeq.core.ReverbMath
import app.spaceeq.core.RoomPreset
import app.spaceeq.core.SPACE_PRESETS
import app.spaceeq.core.VirtMode
import kotlin.math.roundToInt

/** Two columns on wide screens (the Fold's inner display), one column otherwise. */
@Composable
fun Panes(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    val compact = LocalLayout.current == LayoutKind.COMPACT
    val gap = if (compact) 8.dp else 12.dp
    val side = if (compact) 8.dp else 16.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 600.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) { left() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) { right() }
            }
        } else {
            Column(Modifier.padding(horizontal = side), verticalArrangement = Arrangement.spacedBy(gap)) { left(); right() }
        }
    }
}

@Composable
fun SpaceScreen(chip: String?, scroll: ScrollState = rememberScrollState(), header: Boolean = true) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val s = profile.space
    val sw = profile.switches
    val caps by Engine.caps.collectAsState()
    val refused by app.spaceeq.core.VirtSupport.refusedSet.collectAsState()
    val speakerRefused = app.spaceeq.core.VirtSupport.key("TRANSAURAL", route.kind) in refused
    var more by remember { mutableStateOf(false) }
    fun setControls(f: (ReverbControls) -> ReverbControls) = Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(controls = f(p.space.controls)))) }

    val ui by Engine.ui.collectAsState()
    Column(Modifier.verticalScroll(scroll).padding(bottom = navClearance())) {
        if (header) ScreenHeader("Space", "Room and stage around your music", chip) else Spacer(Modifier.height(topGap()))
        Panes(left = {
            Card { HeaderSwitch("Space effects", sw.space, { Engine.setToggle(Toggle.SPACE, it) }, "Master switch for reverb and virtualizer") }
            Card {
                H2("Styles")
                ChipFlow { app.spaceeq.core.EFFECT_STYLES.forEach { st -> PresetChip(st.label, profile.style == st.id) { Engine.applyStyle(st) } } }
                Text(app.spaceeq.core.EFFECT_STYLES.firstOrNull { it.id == profile.style }?.blurb ?: "One tap sets the room, the virtualizer and a few tone settings together", color = a.muted, fontSize = 13.sp)
            }
            Card {
                H2("Space amount")
                LabeledSlider("Amount", s.amount / 100f, "${s.amount}%", { v -> Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = (v * 100).roundToInt())) } })
                ChipFlow { SPACE_PRESETS.forEach { p -> PresetChip(p.label, s.presetId == p.id) { Engine.updateProfile { it.copy(space = it.space.withPreset(p)) } } } }
            }
            Card(Modifier.alpha(if (sw.reverbOn) 1f else .55f)) {
                HeaderSwitch("Reverb", sw.reverb, { Engine.setToggle(Toggle.REVERB, it) }, if (sw.space) null else "Held off by the Space switch")
                val rooms = RoomPreset.entries
                for (row in rooms.chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { r -> RoomTile(r, s.room == r, Modifier.weight(1f)) { Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(room = r, controls = r.controls))) } } }
                    }
                }
                LabeledSlider("Size", s.controls.size, ReverbMath.sizeLabel(s.controls.size), { v -> setControls { it.copy(size = v) } })
                LabeledSlider("Decay", s.controls.decay, Fmt.sec(ReverbMath.effectiveDecayMs(s.controls, caps)), { v -> setControls { it.copy(decay = v) } })
                LabeledSlider("Wet", s.controls.wet, Fmt.db(ReverbMath.wetDb(s.controls.wet)), { v -> setControls { it.copy(wet = v) } })
                Text(if (more) "Less" else "More: pre-delay, damping, density", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(role = Role.Button) { more = !more }.padding(vertical = 4.dp))
                AnimatedVisibility(more) {
                    Column {
                        if (caps.preDelayMode == PreDelayMode.NONE) Text("Pre-delay: not supported on this device", color = a.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                        else LabeledSlider("Pre-delay", s.controls.preDelay, "${(s.controls.preDelay * ReverbMath.preDelayMaxMs(caps)).roundToInt()} ms", { v -> setControls { it.copy(preDelay = v) } })
                        LabeledSlider("Damping", s.controls.damping, Fmt.pct(s.controls.damping), { v -> setControls { it.copy(damping = v) } })
                        LabeledSlider("Density", s.controls.density, Fmt.pct(s.controls.density), { v -> setControls { it.copy(density = v) } })
                    }
                }
            }
        }, right = {
            Card(Modifier.alpha(if (sw.virtOn) 1f else .55f)) {
                HeaderSwitch("Virtualizer", sw.virtualizer, { Engine.setToggle(Toggle.VIRTUALIZER, it) }, if (sw.space) null else "Held off by the Space switch")
                Segmented(VirtMode.entries.map { it.label }, s.virtMode.ordinal, { i -> Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(virtMode = VirtMode.entries[i]))) } })
                LabeledSlider("Strength", s.virtStrength, Fmt.pct(s.virtStrength), { v -> Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(virtStrength = v))) } })
                Text(
                    when (s.virtMode) {
                        VirtMode.AUTO -> if (route.cls == app.spaceeq.core.DeviceClass.HEADPHONES) "Auto: binaural stage on ${route.name}" else if (speakerRefused) "Auto: transaural is not available on this output, using the device's own mode" else "Auto: transaural widening on ${route.name}"
                        VirtMode.HEADPHONES -> "Binaural stage on ${route.name}"
                        VirtMode.SPEAKER -> if (speakerRefused) "Speaker mode is unavailable on ${route.name} (the device refused it); using automatic mode" else "Transaural widening on ${route.name}"
                        VirtMode.OFF -> "Virtualizer is off for ${route.cls.label.lowercase()}"
                    }, color = a.muted, fontSize = 13.sp,
                )
                Text("These settings are saved for ${route.cls.label.lowercase()} and switch automatically with the output.", color = a.muted, fontSize = 12.sp)
            }
            CaptureOnlyCard()
            // the hero is only on the folded Home; elsewhere the shape is chosen in Settings
            if (LocalLayout.current == LayoutKind.FOLDED) Card {
                H2("Hero shape")
                HeroShapeChips(ui.hero)
            }
        })
    }
}

@Composable
private fun RoomTile(r: RoomPreset, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val a = LocalAccent.current
    val poly = remember(r) {
        when (r) {
            RoomPreset.PLATE -> RoundedPolygon.circle(numVertices = 9)
            else -> RoundedPolygon.star(when (r) { RoomPreset.SMALL_ROOM -> 5; RoomPreset.STUDIO -> 6; RoomPreset.HALL -> 8; RoomPreset.LARGE_HALL -> 9; else -> 12 }, 1f, .8f, CornerRounding(.45f), CornerRounding(.45f))
        }
    }
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(if (selected) a.container else a.surfaceHigh).clickable(role = Role.RadioButton, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(Modifier.size(40.dp)) {
            val p = CookieShape.cubicsToPath(poly.cubics, size.width / 2, size.height / 2, size.width / 2 * .92f, 0f)
            drawPath(p, if (selected) a.primary else a.outline)
        }
        Text(r.label, color = a.text, fontSize = 13.sp, maxLines = 1)
    }
}
