package app.spaceeq.ui

import androidx.compose.foundation.Canvas
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import app.spaceeq.core.DeviceChoice
import app.spaceeq.core.DeviceCaps
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.Layers
import app.spaceeq.core.TargetCurve
import app.spaceeq.core.ToneConfig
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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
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
fun ToneScreen(chip: String?) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val profile by Engine.profile.collectAsState()
    val route by Engine.route.collectAsState()
    val auto by Engine.autoEq.collectAsState()
    val saved by Engine.autoEqSaved.collectAsState()
    val ddcNow by Engine.ddc.collectAsState()
    var ddcPicker by remember { mutableStateOf(false) }
    val t = profile.tone
    val sw = profile.switches
    var sel by remember { mutableIntStateOf(5) }
    var picker by remember { mutableStateOf(false) }
    var editKey by remember { mutableStateOf<String?>(null) }
    var pickFor by remember { mutableStateOf<DeviceChoice?>(null) }
    var ddcMsg by remember { mutableStateOf<String?>(null) }
    val plan = remember(profile, auto, route, ddcNow) { EffectPlan.build(profile, DeviceCaps.current(), route.cls, route.kind, auto?.profile, ddcNow) }
    fun setTone(f: (ToneConfig) -> ToneConfig) = Engine.updateProfile { p -> p.copy(tone = f(p.tone)) }
    val pickDdc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c -> val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0 && c.moveToFirst()) c.getString(i) else null }
        }.getOrNull() ?: "DDC"
        val text = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(2_000_000).toString(Charsets.UTF_8) } }.getOrNull()
        ddcMsg = if (text == null) "Could not read that file" else Engine.importDdc(name, text).fold({ "Imported ${it.sections} sections" }, { it.message })
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = navClearance())) {
        ScreenHeader("Tone", "Drag the points to shape it", chip)
        Panes(left = {
            Card { HeaderSwitch("Tone effects", sw.tone, { Engine.setToggle(Toggle.TONE, it) }, "Master switch for everything on this screen") }
            Card(Modifier.alpha(if (sw.autoEqOn) 1f else .55f)) {
                HeaderSwitch("AutoEQ", sw.autoeq, { Engine.setToggle(Toggle.AUTOEQ, it) }, if (sw.tone) "Headphone correction, under your own curve" else "Held off by the Tone switch")
                val headphones = route.cls == DeviceClass.HEADPHONES
                val status = when {
                    auto != null -> "Applied: ${auto!!.profile.label} on ${route.name}"
                    headphones -> "No profile for ${route.name}"
                    saved.isNotEmpty() -> "Output is ${route.name}. " + saved.values.joinToString("; ") { "Assigned to ${it.deviceName} \u2014 not connected" }
                    else -> "Output is ${route.name}"
                }
                Text(status, color = if (auto != null) a.primary else a.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (headphones && auto == null) ChipFlow { PresetChip("Pick a profile for ${route.name}", false) { pickFor = DeviceChoice(route.key, route.name, "") } }
                if (saved.isEmpty()) Text("No profiles yet", color = a.text, fontSize = 16.sp)
                saved.values.forEach { d ->
                    val live = auto?.key == d.key
                    Column(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(a.surfaceHigh).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${d.deviceName} \u00b7 ${if (live) "applied" else "not connected"}", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("${d.profile.label} · ${d.profile.source} · preamp ${Fmt.db1(d.profile.preampDb)}", color = a.muted, fontSize = 12.sp)
                        ChipFlow {
                            PresetChip("Edit", false) { editKey = d.key }
                            PresetChip("Change", false) { pickFor = DeviceChoice(d.key, d.deviceName, "") }
                            if (headphones && !live && auto == null) {
                                PresetChip("Assign to ${route.name}", false) { Engine.assignAutoEq(d.profile, route.key, route.name) }
                                PresetChip("Move to ${route.name}", false) { Engine.assignAutoEq(d.profile, route.key, route.name); Engine.assignAutoEq(null, d.key, d.deviceName) }
                            }
                            PresetChip("Remove", false) { Engine.assignAutoEq(null, d.key, d.deviceName) }
                        }
                    }
                }
                ChipFlow { PresetChip("Choose profile", false) { picker = true } }
                Text("Remembered per output (Bluetooth address, else name) and switched in when it connects.", color = a.muted, fontSize = 12.sp)
            }
            Card(Modifier.alpha(if (sw.tone) 1f else .55f)) {
                H2("Target curve")
                ChipFlow { TargetCurve.entries.forEach { tg -> PresetChip(tg.label, t.target == tg) { setTone { it.copy(target = tg) } } } }
                if (auto != null && t.target != TargetCurve.OFF) Text("AutoEQ profiles are already fitted to Harman, so only the difference to Harman is added.", color = a.muted, fontSize = 12.sp)
                LabeledSlider("Bass tilt", (t.bassTilt + Layers.TILT_MAX) / (2 * Layers.TILT_MAX), Fmt.db1(t.bassTilt), { v -> setTone { it.copy(bassTilt = ((v * 2 * Layers.TILT_MAX - Layers.TILT_MAX) * 2).roundToInt() / 2f) } })
                LabeledSlider("Treble tilt", (t.trebleTilt + Layers.TILT_MAX) / (2 * Layers.TILT_MAX), Fmt.db1(t.trebleTilt), { v -> setTone { it.copy(trebleTilt = ((v * 2 * Layers.TILT_MAX - Layers.TILT_MAX) * 2).roundToInt() / 2f) } })
            }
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
            Card {
                Text("Combined response sent to the effect (all layers, preamp ${Fmt.db1(plan.preampDb)})", color = a.muted, fontSize = 12.sp)
                CombinedCurve(plan.eqGains)
            }
        }, right = {
            Card(Modifier.alpha(if (sw.tone) 1f else .55f)) {
                H2("Bass, loudness and balance")
                LabeledSlider("Bass boost", t.bass / 100f, Fmt.db1(EqMath.bassDb(t.bass)), { v -> setTone { it.copy(bass = (v * 100).roundToInt()) } }, switch = sw.bass, onSwitch = { Engine.setToggle(Toggle.BASS, it) })
                LabeledSlider("Bass shelf frequency", (t.bassFreq - Layers.BASS_FREQ_MIN).toFloat() / (Layers.BASS_FREQ_MAX - Layers.BASS_FREQ_MIN), "${t.bassFreq} Hz",
                    { v -> setTone { it.copy(bassFreq = (Layers.BASS_FREQ_MIN + v * (Layers.BASS_FREQ_MAX - Layers.BASS_FREQ_MIN) / 5f).roundToInt() * 5 ) } })
                LabeledSlider("Loudness", t.loudness / 100f, Fmt.db1(EqMath.loudnessDb(t.loudness)), { v -> setTone { it.copy(loudness = (v * 100).roundToInt()) } }, switch = sw.loudness, onSwitch = { Engine.setToggle(Toggle.LOUDNESS, it) })
                LabeledSlider("Balance", (t.balance + 100) / 200f, when { t.balance == 0 -> "Centre"; t.balance < 0 -> "Left ${-t.balance}%"; else -> "Right ${t.balance}%" },
                    { v -> val b = (v * 200 - 100).roundToInt(); setTone { it.copy(balance = if (kotlin.math.abs(b) < 4) 0 else b) } })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Limiter", color = a.text, fontSize = 16.sp)
                        Text("Stops the V-curve clipping", color = a.muted, fontSize = 13.sp)
                    }
                    FxSwitch(t.limiter, { Engine.setToggle(Toggle.LIMITER, it) }, "Limiter")
                }
            }
            Card(Modifier.alpha(if (sw.compOn) 1f else .55f)) {
                HeaderSwitch("Dynamics", sw.comp, { Engine.setToggle(Toggle.COMP, it) }, if (sw.tone) "Four-band compressor" else "Held off by the Tone switch")
                LabeledSlider("Compression", t.dynamics / 100f, if (t.dynamics == 0) "Off" else "${t.dynamics}%", { v -> setTone { it.copy(dynamics = (v * 100).roundToInt()) } })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Night mode", color = a.text, fontSize = 16.sp)
                        Text("Strong compression with makeup gain and a tighter limiter: quiet parts come up, peaks stay down", color = a.muted, fontSize = 13.sp)
                    }
                    FxSwitch(t.night, { on -> setTone { it.copy(night = on) } }, "Night mode")
                }
            }
            Card(Modifier.alpha(if (sw.tone) 1f else .55f)) {
                H2("Character")
                LabeledSlider("Dynamic bass", t.dynBass / 100f, if (t.dynBass == 0) "Off" else "up to ${Fmt.db1(t.dynBass / 10f)}", { v -> setTone { it.copy(dynBass = (v * 100).roundToInt()) } }, switch = sw.dynBass, onSwitch = { Engine.setToggle(Toggle.DYNBASS, it) })
                Text("Lifts bass at low levels and backs off as it gets loud", color = a.muted, fontSize = 12.sp)
                LabeledSlider("Analog warmth", t.warmth / 100f, if (t.warmth == 0) "Off" else "${t.warmth}%", { v -> setTone { it.copy(warmth = (v * 100).roundToInt()) } }, switch = sw.warmth, onSwitch = { Engine.setToggle(Toggle.WARMTH, it) })
                Text("Low-mid lift, a touch less top end and a soft compressor", color = a.muted, fontSize = 12.sp)
            }
            Card(Modifier.alpha(if (sw.ddcOn) 1f else .55f)) {
                HeaderSwitch("DDC import", sw.ddc, { Engine.setToggle(Toggle.DDC, it) }, if (sw.tone) "ViPER .vdc corrections, remembered per headphones" else "Held off by the Tone switch")
                val d = ddcNow
                Text(if (d == null) "No file loaded" else "${d.name} · ${d.sections} sections at ${d.sampleRate / 1000f} kHz · preamp ${Fmt.db1(d.preampDb)}", color = a.text, fontSize = 14.sp)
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

/** Read-only plot of the summed band gains (30 bands, +-15 dB). */
@Composable
fun CombinedCurve(gains: FloatArray) {
    val a = LocalAccent.current
    Canvas(Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = "Combined equaliser response" }) {
        val w = size.width; val h = size.height
        drawLine(a.outline, Offset(0f, h / 2), Offset(w, h / 2), strokeWidth = 1.dp.toPx())
        val path = Path()
        gains.forEachIndexed { i, g ->
            val x = w * i / (gains.size - 1f); val y = h / 2f - (g / 15f).coerceIn(-1f, 1f) * (h / 2f - 4.dp.toPx())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, a.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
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
