package app.spaceeq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.EqMath
import app.spaceeq.core.EqShape
import app.spaceeq.core.FxId
import app.spaceeq.core.Parametric
import app.spaceeq.core.ParametricConfig
import app.spaceeq.core.PeqBand
import app.spaceeq.core.PeqChannel
import app.spaceeq.core.PeqType
import app.spaceeq.core.Toggle
import app.spaceeq.core.ToneConfig
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Edits shared by the point editor and the graph. */
object Peq {
    private fun set(f: (ParametricConfig) -> ParametricConfig) = setEffects { it.copy(parametric = f(it.parametric)) }

    val bands: List<PeqBand> get() = Engine.profile.value.fx.parametric.bands

    fun update(i: Int, f: (PeqBand) -> PeqBand) = set { c ->
        if (i !in c.bands.indices) c else c.copy(bands = c.bands.toMutableList().also { it[i] = f(it[i]).clamped() })
    }

    /** Adds a peak and returns its index, or -1 when the list is full. */
    fun add(freq: Float, gain: Float): Int {
        val n = bands.size
        if (n >= ParametricConfig.MAX_BANDS) return -1
        set { it.copy(bands = it.bands + PeqBand(freq = tidy(freq), gainDb = (gain * 2).roundToInt() / 2f).clamped()) }
        return n
    }

    fun delete(i: Int) = set { c -> c.copy(bands = c.bands.filterIndexed { k, _ -> k != i }) }

    /** The ten sliders as peak filters that add up to the same curve. */
    fun fromSimple() = set { it.copy(bands = Parametric.fromGraphic(Engine.profile.value.tone.gains)) }

    /** Turning parametric on for the first time keeps the sound: the simple curve is carried over. */
    fun setMode(on: Boolean) {
        val seed = on && bands.isEmpty() && Engine.profile.value.tone.gains.any { it != 0f }
        set { it.copy(on = on, bands = if (seed) Parametric.fromGraphic(Engine.profile.value.tone.gains) else it.bands) }
    }

    /** Three significant figures. */
    fun tidy(f: Float): Float {
        val step = if (f < 100f) 1f else if (f < 1000f) 5f else if (f < 10000f) 50f else 500f
        return (f / step).roundToInt() * step
    }

    fun freqText(f: Float) = if (f < 1000f) "${f.roundToInt()} Hz" else "%.2f".format(f / 1000f).trimEnd('0').trimEnd('.') + " kHz"
}

@Composable
fun EqCard() {
    val profile by Engine.profile.collectAsState()
    val t = profile.tone
    val sw = profile.switches
    val para = profile.fx.parametric
    val selection = LocalGraphSelection.current
    fun setTone(f: (ToneConfig) -> ToneConfig) = Engine.updateProfile { p -> p.copy(tone = f(p.tone)) }
    val summary = when {
        !sw.tone -> "Held off by the Tone switch"
        para.on -> "Parametric · ${para.bands.size} ${if (para.bands.size == 1) "point" else "points"}"
        t.shape == EqShape.CUSTOM -> "Custom curve"
        else -> "${t.shape.label} · depth ${t.depth}%"
    }
    EffectCard("eq", "EQ curve", summary, sw.eq, { Engine.setToggle(Toggle.EQ, it) }, dimmed = !sw.eqOn) {
        Segmented(listOf("Simple", "Parametric"), if (para.on) 1 else 0, { i -> selection.intValue = -1; Peq.setMode(i == 1) })
        if (!para.on) {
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
        } else PointEditor(para)
        FxNote(FxId.PARAMETRIC)
    }
}

@Composable
private fun PointEditor(para: ParametricConfig) {
    val a = LocalAccent.current
    val selection = LocalGraphSelection.current
    val n = para.bands.size
    val i = selection.intValue.let { if (it in 0 until n) it else 0 }
    val b = para.bands.getOrNull(i)

    if (b == null) Note("No points yet. Long-press the graph, tap Add, or start from your simple curve.")
    // one line: step through the points ("3/5" stays whole at large text sizes), add one, delete this one
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (b != null) {
            StepButton("‹", "Previous point") { selection.intValue = (i - 1 + n) % n }
            Text("${i + 1}/$n", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
            StepButton("›", "Next point") { selection.intValue = (i + 1) % n }
        }
        PresetChip("+ Add", false) { val k = Peq.add(1000f, 0f); if (k >= 0) selection.intValue = k }
        if (b != null) PresetChip("Delete", false) { Peq.delete(i); selection.intValue = (i - 1).coerceAtLeast(0) }
    }
    if (b != null) {
        SelectField("Type", PeqType.entries.map { SelectItem(it.name, it.label) }, b.type.name, { k -> Peq.update(i) { it.copy(type = PeqType.valueOf(k)) } })
        val span = ln(PeqBand.FREQ_MAX / PeqBand.FREQ_MIN)
        LabeledSlider("Frequency", ln(b.freq / PeqBand.FREQ_MIN) / span, Peq.freqText(b.freq), { v -> Peq.update(i) { it.copy(freq = Peq.tidy(PeqBand.FREQ_MIN * kotlin.math.exp(v * span))) } })
        if (b.type.usesGain) LabeledSlider("Gain", b.gainDb, Fmt.db1(b.gainDb), { v -> Peq.update(i) { it.copy(gainDb = (v * 2).roundToInt() / 2f) } },
            range = -PeqBand.GAIN_MAX..PeqBand.GAIN_MAX)
        // to the right is wider, that is a lower Q
        val q = ln(PeqBand.Q_MAX / PeqBand.Q_MIN)
        LabeledSlider("Width", ln(PeqBand.Q_MAX / b.q) / q, "Q %.2f".format(b.q), { v -> Peq.update(i) { it.copy(q = (PeqBand.Q_MAX / kotlin.math.E.toFloat().pow(v * q) * 100).roundToInt() / 100f) } })
        Segmented(PeqChannel.entries.map { it.label }, b.channel.ordinal, { k -> Peq.update(i) { it.copy(channel = PeqChannel.entries[k]) } })
    }
    ChipFlow { PresetChip("Start from my simple curve", false) { Peq.fromSimple(); selection.intValue = 0 } }
    if (para.bands.any { it.channel != PeqChannel.BOTH }) Note("On the graph the left channel is the solid line, the right the dashed one.")
    Note(if (padInUse()) "Gamepad: A on the graph, then left/right frequency, up/down gain, L2/R2 width, Y next point, B done."
        else "On the graph: drag a point, pinch for width, long-press empty space to add.")
}

@Composable
private fun StepButton(sign: String, name: String, onClick: () -> Unit) {
    val a = LocalAccent.current
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { Text(sign, color = a.primary, fontSize = 24.sp) }
}
