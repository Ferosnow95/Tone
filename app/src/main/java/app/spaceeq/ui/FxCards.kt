package app.spaceeq.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import app.spaceeq.core.PipelineStages
import app.spaceeq.core.ScriptRef
import app.spaceeq.core.CompanderConfig
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.DynLoudnessConfig
import app.spaceeq.core.EarSafetyConfig
import app.spaceeq.core.EffectsConfig
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.FxId
import app.spaceeq.core.FxRepo
import app.spaceeq.core.FxState
import app.spaceeq.core.FxStatus
import app.spaceeq.core.Hearing
import app.spaceeq.core.HearingResult
import app.spaceeq.core.LiveProgConfig
import app.spaceeq.core.PlayerRow
import app.spaceeq.core.SafetyMode
import app.spaceeq.core.TubeConfig
import app.spaceeq.core.VirtualBassConfig
import app.spaceeq.core.AppChoice
import app.spaceeq.capture.CaptureController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Opens the full screen hearing test. */
val LocalOpenHearing = compositionLocalOf<() -> Unit> { {} }

fun setEffects(f: (EffectsConfig) -> EffectsConfig) = Engine.updateProfile { it.copy(fx = f(it.fx)) }

/** The current app when it is not on the capture engine, else null. */
@Composable
fun captureBlocked(): PlayerRow? {
    val players by Engine.players.collectAsState()
    val app by Engine.currentApp.collectAsState()
    return players.firstOrNull { it.pkg == app }?.takeIf { it.engine != EngineKind.CAPTURE }
}

/** Why the cards below are closed, with the way to open them. */
@Composable
fun NeedsCapture(blocked: PlayerRow) {
    val a = LocalAccent.current
    val capture by CaptureController.state.collectAsState()
    val failed = capture.fallbacks[blocked.pkg]
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        H2("Needs capture")
        Text(failed?.let { "${blocked.label} fell back: $it" } ?: "${blocked.label} uses system effects, which have none of these.", color = a.muted, fontSize = 13.sp)
        ChipFlow {
            if (failed != null) PresetChip("Retry", false) { CaptureController.retry(blocked.pkg) }
            else PresetChip("Switch ${blocked.label} to Capture", false) { Engine.setAppChoice(blocked.pkg, AppChoice.CAPTURE) }
        }
    }
}

/** What the engine last said about one effect, on that effect's card. */
@Composable
fun FxNote(id: FxId) {
    val status by FxStatus.flow.collectAsState()
    StateLine(status[id])
}

@Composable
private fun StateLine(s: FxState?) {
    when (s) {
        is FxState.Failed -> Text("Failed: ${s.error}", color = Accents.WARNING.primary, fontSize = 13.sp)
        is FxState.Unavailable -> Text("Not running: ${s.why}", color = Accents.WARNING.primary, fontSize = 13.sp)
        else -> {}
    }
}

@Composable
fun Note(text: String) = Text(text, color = LocalAccent.current.muted, fontSize = 12.sp)

/** Two effects doing much the same job: say so, stop nothing. */
@Composable
fun Hint(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    val a = LocalAccent.current
    SvgIcon("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 7.8v.1", a.primary, size = 16.dp)
    Text(text, color = a.text, fontSize = 13.sp)
}

/** Label, slider and value on one line, for long lists of values. */
@Composable
fun CompactSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    val a = LocalAccent.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = a.text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.widthIn(min = 52.dp))
        Slider(
            value = value, onValueChange = onChange, valueRange = range, onValueChangeFinished = { Engine.endGesture() },
            modifier = Modifier.weight(1f).height(36.dp).sliderPad().semantics { contentDescription = label },
            colors = SliderDefaults.colors(thumbColor = a.primary, activeTrackColor = a.primary, inactiveTrackColor = a.surfaceHigh),
        )
        Text(valueText, color = a.muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.widthIn(min = 34.dp))
    }
}

private fun gate(enabled: Boolean, tone: Boolean, text: String) = if (!enabled) "Needs capture" else if (!tone) "Held off by the Tone switch" else text

// ---------------------------------------------------------------- Tone

@Composable
fun VirtualBassCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val c = p.fx.virtualBass
    val idle = c.strength == 0
    fun set(f: (VirtualBassConfig) -> VirtualBassConfig) = setEffects { it.copy(virtualBass = f(it.virtualBass)) }
    EffectCard("vbass", "Virtual bass", gate(enabled, p.switches.tone, if (idle) "Off" else "Strength ${c.strength}% · below ${c.cutoffHz} Hz"),
        c.on, { on -> set { it.copy(on = on) } }, dimmed = !c.on || !p.switches.tone, available = enabled, idle = idle) {
        LabeledSlider("Strength", c.strength / 100f, if (idle) "Off" else "${c.strength}%", { v -> set { it.copy(strength = (v * 100).roundToInt()) } })
        LabeledSlider("Cutoff", c.cutoffHz.toFloat(), "${c.cutoffHz} Hz", { v -> set { it.copy(cutoffHz = v.roundToInt()) } },
            range = VirtualBassConfig.CUT_MIN.toFloat()..VirtualBassConfig.CUT_MAX.toFloat())
        Note("Adds harmonics of the deepest notes, so small headphones seem to reach lower.")
        if (p.switches.dynBassOn && p.tone.dynBass > 0) Hint("Dynamic bass is also on; the two add up.")
        FxNote(FxId.VIRTUAL_BASS)
    }
}

@Composable
fun VolumeLoudnessCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val c = p.fx.loudness
    val idle = c.strength == 0
    fun set(f: (DynLoudnessConfig) -> DynLoudnessConfig) = setEffects { it.copy(loudness = f(it.loudness)) }
    EffectCard("dynloud", "Volume-aware loudness", gate(enabled, p.switches.tone, if (idle) "Off" else "${c.strength}% · follows the volume"),
        c.on, { on -> set { it.copy(on = on) } }, dimmed = !c.on || !p.switches.tone, available = enabled, idle = idle) {
        LabeledSlider("Strength", c.strength / 100f, if (idle) "Off" else "${c.strength}%", { v -> set { it.copy(strength = (v * 100).roundToInt()) } })
        LabeledSlider("Flat at", c.referenceDb.toFloat(), "${c.referenceDb} dB", { v -> set { it.copy(referenceDb = v.roundToInt()) } },
            range = DynLoudnessConfig.REF_MIN.toFloat()..DynLoudnessConfig.REF_MAX.toFloat())
        Note("Gives back the bass and treble that quiet listening loses. At the \"flat at\" level and above it does nothing.")
        if (p.switches.loudnessOn && p.tone.loudness > 0) Hint("Loudness is also on; you may want only one of them.")
        FxNote(FxId.DYN_LOUDNESS)
    }
}

/** Boost per band for each ear: left solid, right dashed. */
@Composable
fun HearingGraph(r: HearingResult, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val right = androidx.compose.ui.graphics.lerp(a.primary, a.text, .6f)
    val said = Hearing.FREQS.indices.joinToString { i -> "${hz(Hearing.FREQS[i])}: left ${Fmt.db1(r.left.getOrElse(i) { 0f })}, right ${Fmt.db1(r.right.getOrElse(i) { 0f })}" }
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Hearing match boost. $said" }) {
        Canvas(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 8.dp)) {
            val w = size.width; val h = size.height
            fun x(i: Int) = w * (i + .5f) / Hearing.FREQS.size
            fun y(db: Float) = h - 6.dp.toPx() - (db / Hearing.MAX_OFFSET_DB) * (h - 12.dp.toPx())
            for (db in listOf(0f, 4f, 8f)) drawLine(a.outline.copy(alpha = .6f), Offset(0f, y(db)), Offset(w, y(db)), 1.dp.toPx())
            for ((list, dashed) in listOf(r.left to false, r.right to true)) {
                val colour = if (dashed) right else a.primary
                for (i in 0 until list.size - 1) drawLine(colour, Offset(x(i), y(list[i])), Offset(x(i + 1), y(list[i + 1])), 3.dp.toPx(), StrokeCap.Round,
                    if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())) else null)
                list.forEachIndexed { i, v -> drawCircle(colour, 3.5.dp.toPx(), Offset(x(i), y(v))) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Hearing.FREQS.forEach { Text(hz(it), color = a.muted, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
        Note("Boost 0 to 8 dB · left solid, right dashed")
    }
}

fun hz(f: Float) = if (f < 1000f) "${f.toInt()} Hz" else "${(f / 1000f).toInt()} kHz"

@Composable
fun HearingCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val saved by FxRepo.hearing.collectAsState()
    val open = LocalOpenHearing.current
    val c = p.fx.hearing
    val headphones = route.cls == DeviceClass.HEADPHONES
    val result = saved[route.key].takeIf { headphones }
    val summary = when {
        !headphones -> "Headphones only"
        result == null -> "No test for ${route.name} yet"
        c.strength == 0 -> "Off"
        else -> "${c.strength}% · tested on ${route.name}"
    }
    EffectCard("hearing", "Hearing match", gate(enabled, p.switches.tone, summary), c.on, { on -> setEffects { it.copy(hearing = it.hearing.copy(on = on)) } },
        dimmed = !c.on || !p.switches.tone, available = enabled) {
        if (result != null) {
            HearingGraph(result)
            LabeledSlider("Strength", c.strength / 100f, if (c.strength == 0) "Off" else "${c.strength}%", { v -> setEffects { it.copy(hearing = it.hearing.copy(strength = (v * 100).roundToInt())) } })
        }
        if (headphones) ChipFlow {
            PresetChip(if (result == null) "Start the test" else "Retake", false, open)
            if (result != null) PresetChip("Forget", false) { FxRepo.saveHearing(route.key, null) }
        }
        Note("A few minutes in a quiet room. Not a medical test.")
        FxNote(FxId.HEARING)
    }
}

// ---------------------------------------------------------------- Dynamics

private val GRANULARITY = listOf("Very low", "Low", "Medium", "High", "Extreme")
private val TRANSFORMS = listOf("Uniform", "Wavelet", "Undersampling", "Time domain")

@Composable
fun CompanderCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val c = p.fx.compander
    val idle = c.gains.all { it == 0f }
    fun set(f: (CompanderConfig) -> CompanderConfig) = setEffects { it.copy(compander = f(it.compander)) }
    val moved = c.gains.count { it != 0f }
    // a compander with every band at zero is still worth opening: that is where it is set up
    EffectCard("compander", "Multiband compander", gate(enabled, p.switches.tone, if (idle) "Off · all bands at zero" else "$moved of ${CompanderConfig.BANDS} bands set"),
        c.on, { on -> set { it.copy(on = on) } }, dimmed = !c.on || !p.switches.tone, available = enabled) {
        Note("Below zero evens a band out, above zero adds punch.")
        Column {
            c.freqs.forEachIndexed { i, f ->
                val g = c.gains[i]
                CompactSlider(if (f < 1000f) "${f.toInt()}" else "%.1fk".format(f / 1000f), if (g == 0f) "0" else "%+.1f".format(g), g,
                    -CompanderConfig.GAIN_MAX..CompanderConfig.GAIN_MAX) { v ->
                    val s = (v * 10).roundToInt() / 10f
                    set { it.copy(gains = it.gains.toMutableList().also { l -> l[i] = s }) }
                }
            }
        }
        LabeledSlider("Time constant", c.timeConstant, "%.2f s".format(c.timeConstant), { v -> set { it.copy(timeConstant = (v * 100).roundToInt() / 100f) } },
            range = CompanderConfig.TC_MIN..CompanderConfig.TC_MAX)
        SelectField("Detail", GRANULARITY.mapIndexed { i, n -> SelectItem("$i", n) }, "${c.granularity}", { k -> set { it.copy(granularity = k.toInt()) } })
        SelectField("Transform", TRANSFORMS.mapIndexed { i, n -> SelectItem("$i", n) }, "${c.resolution}", { k -> set { it.copy(resolution = k.toInt()) } })
        if (!idle) ChipFlow { PresetChip("Zero all bands", false) { set { it.copy(gains = List(CompanderConfig.BANDS) { 0f }) } } }
        if (p.switches.compOn && (p.tone.dynamics > 0 || p.tone.night)) Hint("The Compressor is also on; together they can sound flat.")
        FxNote(FxId.COMPANDER)
    }
}

@Composable
fun TubeCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val c = p.fx.tube
    EffectCard("tube", "Vacuum tube", gate(enabled, p.switches.tone, "Drive ${Fmt.db1(c.driveDb)}"), c.on, { on -> setEffects { it.copy(tube = it.tube.copy(on = on)) } },
        dimmed = !c.on || !p.switches.tone, available = enabled) {
        LabeledSlider("Drive", c.driveDb, Fmt.db1(c.driveDb), { v -> setEffects { it.copy(tube = it.tube.copy(driveDb = (v * 2).roundToInt() / 2f)) } },
            range = TubeConfig.MIN..TubeConfig.MAX)
        Note("Simulated tube stage that adds harmonics.")
        FxNote(FxId.TUBE)
    }
}

@Composable
private fun Bar(share: Float, colour: Color) {
    val a = LocalAccent.current
    Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(a.surfaceHigh)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(10.dp).background(colour))
    }
}

@Composable
fun EarSafetyCard(enabled: Boolean) {
    val a = LocalAccent.current
    val p by Engine.profile.collectAsState()
    val dose by FxRepo.dose.collectAsState()
    val c = p.fx.earSafety
    fun set(f: (EarSafetyConfig) -> EarSafetyConfig) = setEffects { it.copy(earSafety = f(it.earSafety)) }
    val week = dose.weekPercent.roundToInt()
    EffectCard("earsafety", "Ear safety", if (!enabled) "Needs capture" else "Estimate · $week% of the weekly allowance", c.on, { on -> set { it.copy(on = on) } }, available = enabled) {
        Text(if (dose.estimatedDba > 0f) "About ${dose.estimatedDba.roundToInt()} dBA now (estimate)" else "No level yet", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("This week $week% · today ${dose.todayPercent.roundToInt()}%, ${dose.todayMinutes} min", color = a.muted, fontSize = 13.sp)
            Bar(dose.weekPercent / 100f, if (dose.weekPercent >= 80f) Accents.WARNING.primary else a.primary)
        }
        if (dose.reductionDb < -.1f || dose.reductionDb > .1f) Note("Turned down by %.1f dB".format(kotlin.math.abs(dose.reductionDb)))
        Segmented(SafetyMode.entries.map { it.label }, c.mode.ordinal, { i -> set { it.copy(mode = SafetyMode.entries[i]) } })
        Note(when (c.mode) {
            SafetyMode.MONITOR -> "Only counts."
            SafetyMode.NUDGE -> "Sends a notification at 80% and 100% of the week."
            SafetyMode.AUTO_GUARD -> "Turns loud passages down towards the ceiling."
        })
        if (c.mode == SafetyMode.AUTO_GUARD) LabeledSlider("Ceiling", c.ceilingDba.toFloat(), "${c.ceilingDba} dBA", { v -> set { it.copy(ceilingDba = v.roundToInt()) } },
            range = EarSafetyConfig.CEIL_MIN.toFloat()..EarSafetyConfig.CEIL_MAX.toFloat())
        HeaderSwitchSmall("Spike guard", "Catches sudden loud bursts", c.spikeGuard) { v -> set { it.copy(spikeGuard = v) } }
        HeaderSwitchSmall("Skip the speaker", "Only counts headphones and other outputs", c.skipSpeaker) { v -> set { it.copy(skipSpeaker = v) } }
        LabeledSlider("Headphones at full volume", c.maxSplDb.toFloat(), "${c.maxSplDb} dB", { v -> set { it.copy(maxSplDb = v.roundToInt()) } },
            range = EarSafetyConfig.SPL_MIN.toFloat()..EarSafetyConfig.SPL_MAX.toFloat())
        Note("Every number here is an estimate from the digital signal and that loudness figure, not a measurement.")
        ChipFlow { PresetChip("Reset the week", false) { FxRepo.resetDose() } }
        FxNote(FxId.EAR_SAFETY)
    }
}

@Composable
fun HeaderSwitchSmall(title: String, sub: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val a = LocalAccent.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = a.text, fontSize = 15.sp)
            Note(sub)
        }
        FxSwitch(checked, onChecked, title)
    }
}

/** The sliders and choices a script declares. */
@Composable
private fun ScriptParams(id: String, values: Map<String, Float>) {
    val params = remember(id, values) { FxRepo.params(id, values) }
    fun put(key: String, v: Float) = setEffects { f -> f.copy(liveProg = f.liveProg.copy(values = f.liveProg.values + (id to (f.liveProg.values[id].orEmpty() + (key to v))))) }
    params.forEach { q ->
        if (q.options.isNotEmpty()) SelectField(q.label, q.options.mapIndexed { i, n -> SelectItem("$i", n.trim()) }, "${q.value.roundToInt()}", { k -> put(q.key, k.toFloat()) })
        else if (q.max > q.min) // a wide range needs no decimals on a whole value
        LabeledSlider(q.label, q.value, if (q.max - q.min >= 100f && q.value == q.value.roundToInt().toFloat()) "${q.value.roundToInt()}" else q.format(q.value), { v -> put(q.key, q.clamp(v)) }, range = q.min..q.max)
    }
    if (values.isNotEmpty()) ChipFlow { PresetChip("Reset parameters", false) { setEffects { f -> f.copy(liveProg = f.liveProg.copy(values = f.liveProg.values - id)) } } }
}

/** What the engine last said about one script. */
@Composable
private fun ScriptNote(id: String) {
    val status by FxStatus.scripts.collectAsState()
    StateLine(status[id])
}

@Composable
fun DepthCard(enabled: Boolean) {
    val p by Engine.profile.collectAsState()
    val l = p.fx.liveProg
    val id = LiveProgConfig.DEPTH
    val values = l.values[id].orEmpty()
    val strength = remember(values) { FxRepo.params(id, values).firstOrNull()?.value?.roundToInt() }
    val summary = when {
        !enabled -> "Needs capture"
        strength == 0 -> "Off"
        else -> "Short cross-delays" + (strength?.let { " · strength $it" } ?: "")
    }
    EffectCard("depthfx", "Depth surround", summary, l.depthOn, { on -> setEffects { it.copy(liveProg = it.liveProg.depth(on)) } }, available = enabled, idle = strength == 0) {
        ScriptParams(id, values)
        if (l.depthOn) ScriptNote(id)
    }
}

private const val UP = "M12 19V5M6 11l6-6 6 6"
private const val DOWN = "M12 5v14M6 13l6 6 6-6"

/** An arrow button. At the end of the list it stays focusable, so the D-pad does not lose its place, and only looks spent. */
@Composable
private fun MoveButton(icon: String, label: String, possible: Boolean, onClick: () -> Unit) {
    val a = LocalAccent.current
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; if (!possible) stateDescription = "Not possible here" },
        contentAlignment = Alignment.Center,
    ) { SvgIcon(icon, if (possible) a.text else a.muted.copy(alpha = .35f), size = 20.dp) }
}

/** One script of the stack: name and switch, order and removal, and its parameters when opened. */
@Composable
private fun ScriptRow(place: Int, count: Int, ref: ScriptRef, name: String, blurb: String, values: Map<String, Float>, open: Boolean, onOpen: () -> Unit) {
    val a = LocalAccent.current
    fun change(f: (LiveProgConfig) -> LiveProgConfig) = setEffects { it.copy(liveProg = f(it.liveProg)) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, a.outline, RoundedCornerShape(16.dp)).padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = if (open) "Close $name" else "Open $name", onClick = onOpen)
                    .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("${place + 1}. $name", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                SvgIcon(if (open) "M7 14l5-5 5 5" else "M7 10l5 5 5-5", a.muted, size = 20.dp)
            }
            FxSwitch(ref.on, { on -> change { it.enable(ref.id, on) } }, name)
        }
        ScriptNote(ref.id)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MoveButton(UP, "Move $name up", place > 0) { change { it.move(ref.id, -1) } }
            MoveButton(DOWN, "Move $name down", place < count - 1) { change { it.move(ref.id, 1) } }
            Box(Modifier.weight(1f))
            TextButton({ change { it.remove(ref.id) } }, Modifier.semantics { contentDescription = "Remove $name" }) { Text("Remove", color = a.primary) }
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(end = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (blurb.isNotEmpty()) Note(blurb)
                ScriptParams(ref.id, values)
            }
        }
    }
}

@Composable
fun ScriptsCard(enabled: Boolean) {
    val a = LocalAccent.current
    val p by Engine.profile.collectAsState()
    val changes by FxRepo.changes.collectAsState()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf("") }
    val l = p.fx.liveProg
    val scripts = remember(changes) { FxRepo.scripts().filter { !it.hidden && it.id != LiveProgConfig.DEPTH } }
    fun name(id: String) = scripts.firstOrNull { it.id == id }?.name ?: PipelineStages.scriptName(id)
    fun add(id: String) = setEffects { it.copy(liveProg = it.liveProg.add(id)) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val id = withContext(Dispatchers.IO) { FxRepo.importScript(uri) }
            failed = id == null
            if (id != null) add(id)
        }
    }
    val summary = when {
        !enabled -> "Needs capture"
        l.stack.isEmpty() -> "No script added"
        !l.scriptsOn -> "Off"
        else -> l.active.joinToString(" · ") { name(it) }
    }
    // with nothing added there is nothing to switch on, so the header only opens the card
    EffectCard(
        "scripts", "Scripts", summary, l.scriptsOn, if (l.stack.isEmpty()) null else ({ on -> setEffects { it.copy(liveProg = it.liveProg.scripts(on)) } }),
        available = enabled, keepOpen = true,
    ) {
        Note(if (l.stack.isEmpty()) "Add up to three. Import takes .eel files." else "They run from top to bottom.")
        l.stack.forEachIndexed { i, ref ->
            key(ref.id) {
                ScriptRow(i, l.stack.size, ref, name(ref.id), scripts.firstOrNull { it.id == ref.id }?.blurb.orEmpty(), l.values[ref.id].orEmpty(), opened == ref.id) {
                    opened = if (opened == ref.id) "" else ref.id
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (l.full) .45f else 1f).clip(RoundedCornerShape(16.dp)).border(1.dp, a.primary, RoundedCornerShape(16.dp))
                .clickable(enabled = !l.full, role = Role.Button) { picking = true }.semantics(mergeDescendants = true) { contentDescription = "Add script" },
            contentAlignment = Alignment.Center,
        ) { Text("Add script", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        if (l.full) Note("Three scripts is the limit. Remove one to add another.")
        if (failed) Text("That file is not a script: it needs a .eel name and @init and @sample sections.", color = Accents.WARNING.primary, fontSize = 13.sp)
    }
    if (picking) {
        val items = scripts.filter { s -> l.stack.none { it.id == s.id } }
            .map { SelectItem(it.id, it.name, it.group, it.blurb.ifEmpty { null }, deletable = it.user) }
        SelectSheet(
            "Add script", items, null, { picking = false; opened = it; add(it) }, { picking = false }, "Import",
            { picking = false; importer.launch(arrayOf("*/*")) },
            { id -> FxRepo.deleteScript(id); setEffects { it.copy(liveProg = it.liveProg.remove(id)) } },
        )
    }
}
