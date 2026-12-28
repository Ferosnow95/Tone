package app.spaceeq.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import app.spaceeq.core.DeviceChoice
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.Layers
import app.spaceeq.core.TargetCurve
import app.spaceeq.core.ToneConfig
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.ScrollState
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.Toggle
import androidx.compose.ui.draw.alpha
import app.spaceeq.core.EqMath
import app.spaceeq.core.EqShape
import kotlin.math.roundToInt

@Composable
fun ToneScreen(chip: String?, scroll: ScrollState = rememberScrollState(), header: Boolean = true) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val profile by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val auto by Engine.autoEq.collectAsState()
    val ddcNow by Engine.ddc.collectAsState()
    var ddcPicker by remember { mutableStateOf(false) }
    val t = profile.tone
    val sw = profile.switches
    var picker by remember { mutableStateOf(false) }
    var editKey by remember { mutableStateOf<String?>(null) }
    var pickFor by remember { mutableStateOf<DeviceChoice?>(null) }
    var ddcMsg by remember { mutableStateOf<String?>(null) }
    fun setTone(f: (ToneConfig) -> ToneConfig) = Engine.updateProfile { p -> p.copy(tone = f(p.tone)) }
    val pickDdc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c -> val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0 && c.moveToFirst()) c.getString(i) else null }
        }.getOrNull() ?: "DDC"
        val text = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(2_000_000).toString(Charsets.UTF_8) } }.getOrNull()
        ddcMsg = if (text == null) "Could not read that file" else Engine.importDdc(name, text).fold({ "Imported ${it.sections} sections" }, { it.message })
    }

    Column(Modifier.verticalScroll(scroll).padding(bottom = navClearance())) {
        if (header) {
            ScreenHeader("Tone", "Drag the points to shape it", chip)
            FailureLine(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        } else Spacer(Modifier.height(topGap()))
        fun line(text: String) = if (sw.tone) text else "Held off by the Tone switch"
        Panes(left = {
            Card { HeaderSwitch("Tone effects", sw.tone, { Engine.setToggle(Toggle.TONE, it) }, "Master switch for Tone and Dynamics") }
            EffectCard("eq", "EQ curve", line(if (t.shape == EqShape.CUSTOM) "Custom curve" else "${t.shape.label} · depth ${t.depth}%"), sw.eq, { Engine.setToggle(Toggle.EQ, it) }, dimmed = !sw.eqOn) {
                Segmented(EqShape.entries.map { it.label }, t.shape.ordinal, { i ->
                    when (val s = EqShape.entries[i]) {
                        EqShape.CUSTOM -> setTone { it.copy(shape = EqShape.CUSTOM) }
                        EqShape.FLAT -> setTone { it.copy(shape = EqShape.FLAT, gains = EqMath.shapeGains(EqShape.FLAT, 100)) }
                        else -> setTone { it.copy(shape = s, base = s, gains = EqMath.shapeGains(s, it.depth)) }
                    }
                })
                LabeledSlider("Depth", t.depth / 100f, "${t.depth}%", { v ->
                    val d = (v * 100).roundToInt()
                    setTone { it.copy(depth = d, shape = it.base, gains = EqMath.shapeGains(it.base, d)) }
                })
            }
            EffectCard("bass", "Bass", line("${Fmt.db1(EqMath.bassDb(t.bass))} below ${t.bassFreq} Hz"), sw.bass, { Engine.setToggle(Toggle.BASS, it) }, dimmed = !sw.bassOn) {
                LabeledSlider("Bass boost", t.bass / 100f, Fmt.db1(EqMath.bassDb(t.bass)), { v -> setTone { it.copy(bass = (v * 100).roundToInt()) } })
                LabeledSlider("Bass shelf frequency", (t.bassFreq - Layers.BASS_FREQ_MIN).toFloat() / (Layers.BASS_FREQ_MAX - Layers.BASS_FREQ_MIN), "${t.bassFreq} Hz",
                    { v -> setTone { it.copy(bassFreq = (Layers.BASS_FREQ_MIN + v * (Layers.BASS_FREQ_MAX - Layers.BASS_FREQ_MIN) / 5f).roundToInt() * 5 ) } })
            }
            EffectCard("loudness", "Loudness", line(Fmt.db1(EqMath.loudnessDb(t.loudness))), sw.loudness, { Engine.setToggle(Toggle.LOUDNESS, it) }, dimmed = !sw.loudnessOn) {
                LabeledSlider("Loudness", t.loudness / 100f, Fmt.db1(EqMath.loudnessDb(t.loudness)), { v -> setTone { it.copy(loudness = (v * 100).roundToInt()) } })
            }
            val balance = when { t.balance == 0 -> "Centre"; t.balance < 0 -> "Left ${-t.balance}%"; else -> "Right ${t.balance}%" }
            EffectCard("balance", "Balance", line(balance), true, null, dimmed = !sw.tone) {
                LabeledSlider("Balance", (t.balance + 100) / 200f, balance, { v -> val b = (v * 200 - 100).roundToInt(); setTone { it.copy(balance = if (kotlin.math.abs(b) < 4) 0 else b) } })
            }
        }, right = {
            Text("Headphone correction", color = a.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
            val headphones = route.cls == DeviceClass.HEADPHONES
            val used = auto?.takeIf { headphones }
            EffectCard("autoeq", "AutoEQ", line(used?.profile?.label ?: if (headphones) "No profile for ${route.name}" else "Headphones only"),
                sw.autoeq, { Engine.setToggle(Toggle.AUTOEQ, it) }, dimmed = !sw.autoEqOn) {
                if (used != null) {
                    Column {
                        Text(used.profile.name, color = a.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text("${used.profile.source} · preamp ${Fmt.db1(used.profile.preampDb)}", color = a.muted, fontSize = 13.sp)
                        Text("For ${route.name}", color = a.muted, fontSize = 13.sp)
                    }
                    ChipFlow {
                        PresetChip("Change", false) { pickFor = DeviceChoice(used.key, used.deviceName, "") }
                        PresetChip("Edit", false) { editKey = used.key }
                    }
                } else if (headphones) ChipFlow { PresetChip("Choose profile", false) { pickFor = DeviceChoice(route.key, route.name, "") } }
                else {
                    Text("The output is ${route.name}. A profile applies while its headphones are connected.", color = a.muted, fontSize = 13.sp)
                    ChipFlow { PresetChip("Choose profile", false) { picker = true } }
                }
            }
            val tilted = t.bassTilt != 0f || t.trebleTilt != 0f
            EffectCard("target", "Target and tilt", line(if (t.target == TargetCurve.OFF && !tilted) "Off" else listOfNotNull(t.target.takeIf { it != TargetCurve.OFF }?.label, if (tilted) "tilt ${Fmt.db1(t.bassTilt)} / ${Fmt.db1(t.trebleTilt)}" else null).joinToString(", ")),
                true, null, dimmed = !sw.tone) {
                SelectField("Target curve", TargetCurve.entries.map { SelectItem(it.name, it.label) }, t.target.name, { k -> setTone { it.copy(target = TargetCurve.valueOf(k)) } })
                if (used != null && t.target != TargetCurve.OFF) Text("AutoEQ profiles are already fitted to Harman, so only the difference to Harman is added.", color = a.muted, fontSize = 12.sp)
                LabeledSlider("Bass tilt", (t.bassTilt + Layers.TILT_MAX) / (2 * Layers.TILT_MAX), Fmt.db1(t.bassTilt), { v -> setTone { it.copy(bassTilt = ((v * 2 * Layers.TILT_MAX - Layers.TILT_MAX) * 2).roundToInt() / 2f) } })
                LabeledSlider("Treble tilt", (t.trebleTilt + Layers.TILT_MAX) / (2 * Layers.TILT_MAX), Fmt.db1(t.trebleTilt), { v -> setTone { it.copy(trebleTilt = ((v * 2 * Layers.TILT_MAX - Layers.TILT_MAX) * 2).roundToInt() / 2f) } })
            }
            val d = ddcNow
            EffectCard("ddc", "DDC", line(d?.name ?: "No file loaded"), sw.ddc, { Engine.setToggle(Toggle.DDC, it) }, dimmed = !sw.ddcOn) {
                Text(if (d == null) "ViPER .vdc corrections, remembered per headphones." else "${d.sections} sections at ${d.sampleRate / 1000f} kHz · preamp ${Fmt.db1(d.preampDb)}", color = a.text, fontSize = 14.sp)
                ChipFlow {
                    PresetChip(if (d == null) "Browse DDCs" else "Change", false) { ddcPicker = true }
                    PresetChip("Import file", false) { pickDdc.launch(arrayOf("*/*")) }
                    if (d != null) PresetChip("Remove", false) { Engine.clearDdc() }
                }
                ddcMsg?.let { Text(it, color = a.muted, fontSize = 12.sp) }
                Text("The response is mapped onto the 30 equaliser bands, so narrow notches and phase are approximated.", color = a.muted, fontSize = 12.sp)
            }
        })
    }
    if (picker) AutoEqPicker(null) { picker = false }
    pickFor?.let { d -> AutoEqPicker(d) { pickFor = null } }
    if (ddcPicker) DdcPicker { ddcPicker = false }
    editKey?.let { k -> AutoEqEditor(k) { editKey = null } }
}
