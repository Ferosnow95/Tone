package app.spaceeq.ui

import app.spaceeq.core.LayoutKind
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.ENGINE_REVERBS
import app.spaceeq.core.FxId
import app.spaceeq.core.PreDelayMode
import app.spaceeq.core.Toggle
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
    val noReverb by app.spaceeq.core.ReverbSupport.unavailable.collectAsState()
    val players by Engine.players.collectAsState()
    val current by Engine.currentApp.collectAsState()
    // a captured app gets the native engine's reverb when Android has none
    val reverbHere = !noReverb || players.firstOrNull { it.pkg == current }?.engine == app.spaceeq.core.EngineKind.CAPTURE
    val l = profile.fx.reverb
    val captured = captureBlocked() == null
    val studio = l.useEngine && captured
    fun setControls(f: (ReverbControls) -> ReverbControls) = Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(controls = f(p.space.controls)))) }

    Column(Modifier.verticalScroll(scroll).padding(bottom = navClearance())) {
        if (header) {
            ScreenHeader("Space", "Room and stage around your music", chip)
            FailureLine(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        } else Spacer(Modifier.height(topGap()))
        fun line(text: String) = if (sw.space) text else "Held off by the Space switch"
        Panes(left = {
            Card { HeaderSwitch("Space effects", sw.space, { Engine.setToggle(Toggle.SPACE, it) }, "Master switch for everything on this screen") }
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
            EffectCard("reverb", "Reverb", if (!reverbHere) "Not available on this device" else if (s.amount == 0) "Off" else line(if (studio) "Studio · ${ENGINE_REVERBS.firstOrNull { it.first == l.preset }?.second}" else "${s.room.label} · ${Fmt.sec(ReverbMath.effectiveDecayMs(s.controls, caps))} · wet ${Fmt.db(ReverbMath.wetDb(s.controls.wet))}"),
                sw.reverb, { Engine.setToggle(Toggle.REVERB, it) }, dimmed = !sw.reverbOn, available = reverbHere, idle = s.amount == 0) {
                Segmented(listOf("Adjustable", "Studio presets"), if (l.useEngine) 1 else 0, { i -> setEffects { it.copy(reverb = it.reverb.copy(useEngine = i == 1)) } })
                if (studio) {
                    SelectField("Preset", ENGINE_REVERBS.map { SelectItem("${it.first}", it.second) }, "${l.preset}", { k -> setEffects { it.copy(reverb = it.reverb.copy(preset = k.toInt())) } })
                    Note("Fixed rooms from the capture engine. Size, decay and wet belong to the adjustable reverb.")
                } else {
                    if (l.useEngine) Note("Studio presets need capture, so this app gets the adjustable reverb.")
                    SelectField("Room", RoomPreset.entries.map { SelectItem(it.name, it.label) }, s.room.name, { k ->
                        val r = RoomPreset.valueOf(k)
                        Engine.updateProfile { p -> p.copy(space = p.space.custom(p.space.copy(room = r, controls = r.controls))) }
                    })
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
                FxNote(FxId.ENGINE_REVERB)
            }
        }, right = {
            EffectCard("virtualizer", "Virtualizer", line(if (s.virtStrength * s.amount == 0f) "Off" else "${s.virtMode.label} · strength ${Fmt.pct(s.virtStrength)}"), sw.virtualizer, { Engine.setToggle(Toggle.VIRTUALIZER, it) }, dimmed = !sw.virtOn, idle = s.virtStrength * s.amount == 0f) {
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
            CaptureEffects()
        })
    }
}
