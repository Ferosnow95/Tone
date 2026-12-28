package app.spaceeq.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------------------------------------------------------------- reverb

/** User-facing reverb controls, each 0..1. */
data class ReverbControls(
    val size: Float, val decay: Float, val wet: Float,
    val preDelay: Float, val damping: Float, val density: Float,
)

/**
 * Full EnvironmentalReverb settings in the units the effect expects (millibels, ms, permille), already clamped to
 * what the device accepts. Indices in [unsupported] must never be written.
 */
data class ReverbParams(
    val roomMb: Int, val roomHfMb: Int, val decayMs: Int, val decayHfRatio: Int,
    val reflectionsMb: Int, val reflectionsDelayMs: Int, val reverbMb: Int, val reverbDelayMs: Int,
    val diffusion: Int, val density: Int, val unsupported: Set<Int> = emptySet(),
)

/** Decay values are for the default decay ceiling of 7000 ms (the NXP reverb limit). */
enum class RoomPreset(val label: String, val controls: ReverbControls) {
    STUDIO("Studio", ReverbControls(.25f, .40f, .45f, .10f, .50f, .80f)),
    SMALL_ROOM("Small room", ReverbControls(.15f, .28f, .40f, .05f, .60f, .70f)),
    HALL("Hall", ReverbControls(.60f, .64f, .70f, .35f, .40f, .90f)),
    LARGE_HALL("Large hall", ReverbControls(.80f, .72f, .75f, .55f, .35f, 1.0f)),
    CATHEDRAL("Cathedral", ReverbControls(1.0f, .80f, .85f, .80f, .25f, 1.0f)),
    PLATE("Plate", ReverbControls(.45f, .59f, .65f, .0f, .05f, 1.0f)),
}

object ReverbMath {
    const val OFF_MB = -9000
    const val MIN_DECAY_MS = 300

    /** Decay slider on a log scale from 0.3 s to the device maximum. */
    fun decayBaseMs(decay: Float, maxMs: Int = 7000): Int =
        (MIN_DECAY_MS * (maxMs.toDouble() / MIN_DECAY_MS).pow(decay.coerceIn(0f, 1f).toDouble())).roundToInt()

    /** Size scales decay by 0.6 to 1.6 (about 1.0 in the middle). */
    fun sizeFactor(size: Float): Double = 0.6 * (8.0 / 3.0).pow(size.coerceIn(0f, 1f).toDouble())

    fun effectiveDecayMs(c: ReverbControls, caps: DeviceCaps = DeviceCaps.current()): Int =
        (decayBaseMs(c.decay, caps.decayMax) * sizeFactor(c.size)).roundToInt().coerceIn(MIN_DECAY_MS, caps.decayMax)

    /** Wet 0..1 to reverb level in millibels: the whole accepted range up to 0 (no boost), floor at 0. */
    fun wetMb(wet: Float, caps: DeviceCaps = DeviceCaps.current()): Int {
        if (wet <= 0.005f) return OFF_MB
        val lo = maxOf(-6000, caps.min(6)); val hi = minOf(0, caps.max(6)).coerceAtLeast(lo)
        return (lo + (hi - lo) * wet.coerceIn(0f, 1f)).roundToInt()
    }
    /** A small trim on the room level as the wet level rises, so the total stays balanced. */
    fun roomMb(wet: Float): Int = -(400 * wet.coerceIn(0f, 1f)).roundToInt()
    fun wetDb(wet: Float): Float = wetMb(wet) / 100f

    /** Longest pre-delay the device takes through the delay it supports; 0 when none. */
    fun preDelayMaxMs(caps: DeviceCaps = DeviceCaps.current()): Int = when (caps.preDelayMode) {
        PreDelayMode.REVERB_DELAY -> caps.max(7); PreDelayMode.REFLECTIONS_DELAY -> caps.max(5); PreDelayMode.NONE -> 0
    }.coerceAtMost(100)

    fun toParams(c: ReverbControls, amount: Float, caps: DeviceCaps = DeviceCaps.current()): ReverbParams {
        val wet = (c.wet * amount).coerceIn(0f, 1f)
        val size = c.size.coerceIn(0f, 1f)
        val damp = c.damping.coerceIn(0f, 1f)
        val dens = c.density.coerceIn(0f, 1f)
        val preMs = (c.preDelay.coerceIn(0f, 1f) * preDelayMaxMs(caps)).roundToInt()
        val uns = HashSet<Int>()
        for (i in 0..9) if (!caps.supported(i)) uns += i
        val sizeDelay = (5 + 60 * size).roundToInt()
        val reflDelay: Int
        val revDelay: Int
        when (caps.preDelayMode) {
            PreDelayMode.REVERB_DELAY -> { revDelay = caps.clamp(7, preMs); reflDelay = caps.clamp(5, sizeDelay) }
            PreDelayMode.REFLECTIONS_DELAY -> { revDelay = 0; uns += 7; reflDelay = caps.clamp(5, sizeDelay + preMs) }
            PreDelayMode.NONE -> { revDelay = 0; uns += 7; reflDelay = caps.clamp(5, sizeDelay) }
        }
        val diffusion = (1000 * (0.25 + 0.75 * size) * (0.4 + 0.6 * dens)).roundToInt()
        val density = (1000 * (0.30 + 0.70 * size) * (0.4 + 0.6 * dens)).roundToInt()
        return ReverbParams(
            roomMb = caps.clamp(0, roomMb(wet)),
            roomHfMb = caps.clamp(1, -(damp * 3000 + size * 1500).roundToInt()),
            decayMs = caps.clamp(2, effectiveDecayMs(c, caps)),
            decayHfRatio = caps.clamp(3, (1000 * (1.3f - 0.8f * damp - 0.25f * size)).roundToInt()),
            reflectionsMb = caps.clamp(4, -(600 + 900 * size).roundToInt()),
            reflectionsDelayMs = reflDelay, reverbMb = caps.clamp(6, wetMb(wet, caps)), reverbDelayMs = revDelay,
            diffusion = caps.clamp(8, diffusion), density = caps.clamp(9, density), unsupported = uns,
        )
    }

    fun inRange(p: ReverbParams) =
        p.roomMb in -9000..0 && p.roomHfMb in -9000..0 && p.decayMs in 100..20000 && p.decayHfRatio in 100..2000 &&
            p.reflectionsMb in -9000..1000 && p.reflectionsDelayMs in 0..300 && p.reverbMb in -9000..2000 &&
            p.reverbDelayMs in 0..100 && p.diffusion in 0..1000 && p.density in 0..1000

    fun sizeLabel(size: Float) = when { size < .2f -> "Tiny"; size < .4f -> "Small"; size < .65f -> "Medium"; size < .85f -> "Large"; else -> "Huge" }
}

// ---------------------------------------------------------------- virtualizer

/** AUTO follows the output: headphones, Bluetooth and wired are binaural, the speaker is transaural when the device allows it. */
enum class VirtMode(val label: String) { AUTO("Auto"), HEADPHONES("Headphones"), SPEAKER("Speaker"), OFF("Off") }

/** [auto] asks the effect to choose its own mode (used when the wanted mode is known to be refused on [routeKey]). */
data class VirtParams(val binaural: Boolean, val strength: Int, val auto: Boolean = false, val routeKey: String = "")

object VirtMath {
    fun toParams(mode: VirtMode, strength: Float, amount: Float, caps: DeviceCaps = DeviceCaps.current(),
                 cls: DeviceClass = DeviceClass.HEADPHONES, routeKey: String = ""): VirtParams? {
        if (mode == VirtMode.OFF) return null
        val s = (strength.coerceIn(0f, 1f) * amount.coerceIn(0f, 1f) * 1000).roundToInt().coerceIn(caps.virtMin, caps.virtMax)
        if (s <= 0) return null
        val binaural = when (mode) { VirtMode.AUTO -> cls == DeviceClass.HEADPHONES; VirtMode.HEADPHONES -> true; else -> false }
        val refused = VirtSupport.refused(if (binaural) "BINAURAL" else "TRANSAURAL", routeKey)
        return VirtParams(binaural, s, refused, routeKey)
    }
}

// ---------------------------------------------------------------- space presets

data class SpacePreset(
    val id: String, val label: String, val room: RoomPreset, val controls: ReverbControls,
    val virtMode: VirtMode, val virtStrength: Float, val amount: Int,
)

val SPACE_PRESETS = listOf(
    SpacePreset("intimate", "Intimate", RoomPreset.SMALL_ROOM, RoomPreset.SMALL_ROOM.controls.copy(wet = .5f), VirtMode.AUTO, .4f, 40),
    SpacePreset("studio", "Studio", RoomPreset.STUDIO, RoomPreset.STUDIO.controls, VirtMode.AUTO, .55f, 55),
    SpacePreset("concert", "Concert hall", RoomPreset.HALL, RoomPreset.HALL.controls, VirtMode.AUTO, .85f, 68),
    SpacePreset("open", "Open air", RoomPreset.LARGE_HALL, ReverbControls(.9f, .32f, .30f, .60f, .70f, .50f), VirtMode.AUTO, 1.0f, 50),
)

data class SpaceConfig(
    val room: RoomPreset = RoomPreset.HALL,
    val controls: ReverbControls = RoomPreset.HALL.controls,
    val virtMode: VirtMode = VirtMode.AUTO,
    val virtStrength: Float = .85f,
    val amount: Int = 68,
    val presetId: String? = "concert",
) {
    val presetLabel get() = SPACE_PRESETS.firstOrNull { it.id == presetId }?.label ?: "Custom"
    fun withPreset(p: SpacePreset) = SpaceConfig(p.room, p.controls, virtMode, p.virtStrength, p.amount, p.id)
    fun custom(c: SpaceConfig = this) = c.copy(presetId = null)
}

// ---------------------------------------------------------------- tone / EQ

enum class EqShape(val label: String) { V("V-shape"), U("U-shape"), FLAT("Flat"), CUSTOM("Custom") }

data class ToneConfig(
    val shape: EqShape = EqShape.V,
    val base: EqShape = EqShape.V,
    val depth: Int = 60,
    val gains: List<Float> = EqMath.shapeGains(EqShape.V, 60),
    val bass: Int = 40,
    val loudness: Int = 30,
    val limiter: Boolean = true,
    /** Corner of the bass shelf in Hz (the bass tuner). */
    val bassFreq: Int = Layers.BASS_FREQ_DEFAULT,
    val target: TargetCurve = TargetCurve.OFF,
    /** Bass and treble tilt in dB, -6..6. */
    val bassTilt: Float = 0f,
    val trebleTilt: Float = 0f,
    /** -100 (left) to 100 (right). */
    val balance: Int = 0,
    val ddc: DdcData? = null,
    /** 0..100 amounts. */
    val warmth: Int = 0,
    val dynBass: Int = 0,
    val dynamics: Int = 0,
    val night: Boolean = false,
)

object EqMath {
    val FREQS = floatArrayOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS = listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val MAX_DB = 12f
    private val V = floatArrayOf(6f, 5f, 3.5f, 1.5f, 0f, -.5f, 0f, 1.8f, 4f, 6f)
    private val U = floatArrayOf(5f, 3f, 1f, -1f, -2f, -2f, -1f, 1f, 3f, 5f)

    fun shapeGains(shape: EqShape, depth: Int): List<Float> {
        val base = when (shape) { EqShape.V -> V; EqShape.U -> U; else -> FloatArray(10) }
        val d = depth.coerceIn(0, 100) / 100f
        return base.map { (it * d * 10).roundToInt() / 10f }
    }

    /** Snap to 0.5 dB and clamp to +-12 dB. */
    fun clampGain(g: Float): Float = ((g * 2).roundToInt() / 2f).coerceIn(-MAX_DB, MAX_DB)

    /** Graph coordinates: y=0 is the top; pad keeps the +-12 dB rails inside the canvas. */
    fun gainToY(g: Float, h: Float, pad: Float): Float = h / 2f - g / MAX_DB * (h / 2f - pad)
    fun yToGain(y: Float, h: Float, pad: Float): Float =
        clampGain((h / 2f - y.coerceIn(pad, h - pad)) / (h / 2f - pad) * MAX_DB)

    /** One cubic segment: control point 1, control point 2, end point (start is the previous end). */
    data class Seg(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float)

    /** Catmull-Rom spline through the points as cubic Beziers (tension 1/6, end points duplicated). */
    fun catmullRom(xs: FloatArray, ys: FloatArray): List<Seg> {
        val n = xs.size
        return (0 until n - 1).map { i ->
            val a = maxOf(i - 1, 0); val d = minOf(i + 2, n - 1)
            Seg(
                xs[i] + (xs[i + 1] - xs[a]) / 6f, ys[i] + (ys[i + 1] - ys[a]) / 6f,
                xs[i + 1] - (xs[d] - xs[i]) / 6f, ys[i + 1] - (ys[d] - ys[i]) / 6f,
                xs[i + 1], ys[i + 1],
            )
        }
    }

    fun bassDb(v: Int) = v.coerceIn(0, 100) / 10f
    fun loudnessDb(v: Int) = v.coerceIn(0, 100) / 10f
    fun loudnessMb(v: Int) = (loudnessDb(v) * 100).roundToInt()

    /** Low shelf response (first order, corner ~120 Hz) evaluated at a band centre. */
    fun shelfDb(freq: Float, boostDb: Float, corner: Float = 120f): Float = boostDb / (1f + (freq / corner) * (freq / corner))

    /** Upper band edges at the geometric mean of neighbouring centres; the last band reaches 20 kHz. */
    fun bandEdges(): FloatArray = FloatArray(10) { i -> if (i == 9) 20000f else sqrt(FREQS[i] * FREQS[i + 1]) }

    /** EQ gains with the bass shelf folded in, limited to what the effect accepts. */
    fun combined(gains: List<Float>, bassDb: Float, lo: Float = -15f, hi: Float = 15f): FloatArray =
        FloatArray(10) { i -> (gains[i] + shelfDb(FREQS[i], bassDb)).coerceIn(lo, hi) }

    fun preampDb(combined: FloatArray, limiter: Boolean): Float =
        if (limiter) 0f else -0.5f * maxOf(0f, combined.max())

    fun shapeName(t: ToneConfig) = when (t.shape) {
        EqShape.V -> "V-curve"; EqShape.U -> "U-curve"; EqShape.FLAT -> "Flat"; EqShape.CUSTOM -> "Custom"
    }
}

// ---------------------------------------------------------------- profile + plan

enum class DeviceClass(val label: String) { HEADPHONES("Headphones"), SPEAKER("Speaker") }

enum class Toggle(val label: String) {
    SPACE("Space"), TONE("Tone"), REVERB("Reverb"), VIRTUALIZER("Virtualizer"), EQ("EQ"), BASS("Bass boost"), LOUDNESS("Loudness"), LIMITER("Limiter"),
    AUTOEQ("AutoEQ"), DDC("DDC"), COMP("Dynamics"), DYNBASS("Dynamic bass"), WARMTH("Warmth"),
}

/** Per-effect and master on/off state. Master off disables its children without touching their own switches. */
data class Switches(
    val space: Boolean = true, val tone: Boolean = true,
    val reverb: Boolean = true, val virtualizer: Boolean = true,
    val eq: Boolean = true, val bass: Boolean = true, val loudness: Boolean = true,
    val autoeq: Boolean = true, val ddc: Boolean = true, val comp: Boolean = true, val dynBass: Boolean = true, val warmth: Boolean = true,
    /** Capture engine only; off until the user turns them on. */
    val crossfeed: Boolean = false, val widen: Boolean = false, val convolver: Boolean = false,
) {
    val crossfeedOn get() = space && crossfeed
    val widenOn get() = space && widen
    val convolverOn get() = space && convolver
    val reverbOn get() = space && reverb
    val virtOn get() = space && virtualizer
    val eqOn get() = tone && eq
    val bassOn get() = tone && bass
    val loudnessOn get() = tone && loudness
    val autoEqOn get() = tone && autoeq
    val ddcOn get() = tone && ddc
    val compOn get() = tone && comp
    val dynBassOn get() = tone && dynBass
    val warmthOn get() = tone && warmth
}

/** Crossfeed modes of the native engine, in its own order. */
val CROSSFEED_MODES = listOf("BS2B weak", "BS2B strong", "Out of head", "Surround 1", "Surround 2", "Realistic surround", "Natural externalisation")

/** Settings that only the capture engine uses. */
data class CaptureFx(
    val crossfeedMode: Int = 0,
    /** Stereo widening, 0..100. */
    val widen: Int = 60,
    /** "builtin:name" or "user:name"; empty when none is chosen. */
    val convolverFile: String = "",
    /** The preamp cut, set by hand or by the meters' "Lower preamp": 0 or negative dB. */
    val trimDb: Float = 0f,
    val trimOn: Boolean = false,
) {
    /** The cut that is heard. */
    val trim: Float get() = if (trimOn) trimDb else 0f

    /** Turns the preamp on and down by [excessDb], from what is heard now. */
    fun lowered(excessDb: Float): CaptureFx = copy(trimDb = (trim - excessDb - .1f).coerceIn(-30f, 0f), trimOn = true)

    /** The slider: moving it below 0 also turns the preamp on. */
    fun withTrim(db: Float): CaptureFx = copy(trimDb = db.coerceIn(-30f, 0f), trimOn = trimOn || db < 0f)
}

data class Profile(val space: SpaceConfig = SpaceConfig(), val tone: ToneConfig = ToneConfig(), val switches: Switches = Switches(), val style: String? = null, val capture: CaptureFx = CaptureFx(), val fx: EffectsConfig = EffectsConfig()) {
    val styleLabel get() = EFFECT_STYLES.firstOrNull { it.id == style }?.label
    fun isOn(t: Toggle): Boolean = when (t) {
        Toggle.SPACE -> switches.space; Toggle.TONE -> switches.tone; Toggle.REVERB -> switches.reverb; Toggle.VIRTUALIZER -> switches.virtualizer
        Toggle.EQ -> switches.eq; Toggle.BASS -> switches.bass; Toggle.LOUDNESS -> switches.loudness; Toggle.LIMITER -> tone.limiter
        Toggle.AUTOEQ -> switches.autoeq; Toggle.DDC -> switches.ddc; Toggle.COMP -> switches.comp; Toggle.DYNBASS -> switches.dynBass; Toggle.WARMTH -> switches.warmth
    }
    /** What actually runs: the switch and its master. */
    fun isEffective(t: Toggle): Boolean = when (t) {
        Toggle.SPACE -> switches.space; Toggle.TONE -> switches.tone; Toggle.REVERB -> switches.reverbOn; Toggle.VIRTUALIZER -> switches.virtOn
        Toggle.EQ -> switches.eqOn; Toggle.BASS -> switches.bassOn; Toggle.LOUDNESS -> switches.loudnessOn; Toggle.LIMITER -> switches.tone && tone.limiter
        Toggle.AUTOEQ -> switches.autoEqOn; Toggle.DDC -> switches.ddcOn; Toggle.COMP -> switches.compOn; Toggle.DYNBASS -> switches.dynBassOn; Toggle.WARMTH -> switches.warmthOn
    }
    fun with(t: Toggle, on: Boolean): Profile = when (t) {
        Toggle.SPACE -> copy(switches = switches.copy(space = on)); Toggle.TONE -> copy(switches = switches.copy(tone = on))
        Toggle.REVERB -> copy(switches = switches.copy(reverb = on)); Toggle.VIRTUALIZER -> copy(switches = switches.copy(virtualizer = on))
        Toggle.EQ -> copy(switches = switches.copy(eq = on)); Toggle.BASS -> copy(switches = switches.copy(bass = on))
        Toggle.LOUDNESS -> copy(switches = switches.copy(loudness = on)); Toggle.LIMITER -> copy(tone = tone.copy(limiter = on))
        Toggle.AUTOEQ -> copy(switches = switches.copy(autoeq = on)); Toggle.DDC -> copy(switches = switches.copy(ddc = on))
        Toggle.COMP -> copy(switches = switches.copy(comp = on)); Toggle.DYNBASS -> copy(switches = switches.copy(dynBass = on)); Toggle.WARMTH -> copy(switches = switches.copy(warmth = on))
    }
}

/** Everything an effect chain needs, computed once from a profile; null means that stage is off (and disabled, not flattened). */
data class EffectPlan(
    val reverb: ReverbParams?, val virt: VirtParams?,
    /** Pre-EQ band gains on the [Grid] (all layers summed) and the band upper edges. */
    val eqGains: FloatArray, val eqEdges: FloatArray, val preampDb: Float, val limiter: Boolean,
    val loudnessMb: Int?,
    /** The DynamicsProcessing effect runs at all (EQ, bass, compressor, balance or limiter wanted). */
    val dpOn: Boolean = true,
    /** The pre-EQ stage inside it is enabled (any EQ layer wanted). */
    val eqStageOn: Boolean = true,
    /** Post-EQ (warmth, applied after the compressor). */
    val postGains: FloatArray = Grid.zeros(), val postStageOn: Boolean = false,
    /** Input gain per channel (left, right): preamp plus balance. */
    val inputGainsDb: FloatArray = floatArrayOf(preampDb, preampDb),
    val mbc: MbcPlan = MbcPlan.OFF,
    val limiterCfg: LimiterCfg = LimiterCfg.DEFAULT,
    val breakdown: EqBreakdown? = null,
) {
    companion object {
        fun build(
            p: Profile, caps: DeviceCaps = DeviceCaps.current(), cls: DeviceClass = DeviceClass.HEADPHONES, routeKey: String = "",
            autoEq: AutoEqProfile? = null, ddc: DdcData? = null,
        ): EffectPlan {
            val sw = p.switches; val t = p.tone
            val amount = p.space.amount / 100f
            val rv = ReverbMath.toParams(p.space.controls, amount, caps).takeIf { sw.reverbOn && amount > 0f && p.space.controls.wet > 0f }
            val virt = VirtMath.toParams(p.space.virtMode, p.space.virtStrength, amount, caps, cls, routeKey).takeIf { sw.virtOn }
            val night = sw.compOn && t.night
            val limiter = sw.tone && (t.limiter || night)
            val b = EqLayers.compute(p, autoEq.takeIf { cls == DeviceClass.HEADPHONES }, caps, ddc)
            val loud = t.loudness.takeIf { sw.loudnessOn && it > 0 }?.let { EqMath.loudnessMb(it).coerceIn(maxOf(0, caps.loudMinMb), caps.loudMaxMb) }

            val dynBassDb = if (sw.dynBassOn && t.dynBass > 0) t.dynBass / 100f * MbcMath.MAX_DYN_BASS_DB else 0f
            val compAmt = if (sw.compOn) t.dynamics / 100f else 0f
            val warm = if (sw.warmthOn) t.warmth / 100f else 0f
            val mbc = MbcMath.build(dynBassDb, compAmt, night, warm)
            val lo = maxOf(EqLayers.MIN_DB, caps.dpMinDb); val hi = minOf(EqLayers.MAX_DB, caps.dpMaxDb)
            val post = Biquad.toGrid(Layers.warmth(warm)).let { g -> FloatArray(Grid.N) { g[it].coerceIn(lo, hi) } }

            val autoOn = autoEq != null && cls == DeviceClass.HEADPHONES && sw.autoEqOn
            val paraOn = sw.eqOn && p.fx.parametric.on && b.parametric.any { it != 0f }
            val layersOn = autoOn || paraOn || ((ddc ?: t.ddc) != null && sw.ddcOn) || (sw.tone && (t.target != TargetCurve.OFF || t.bassTilt != 0f || t.trebleTilt != 0f))
            val eqStage = sw.eqOn || (sw.bassOn && t.bass > 0) || layersOn
            val bal = if (sw.tone) Balance.gains(t.balance) else floatArrayOf(0f, 0f)
            val inGains = floatArrayOf(b.preampDb + bal[0], b.preampDb + bal[1])
            val postOn = warm > 0f
            val dpOn = eqStage || postOn || mbc.on || limiter || (sw.tone && t.balance != 0)
            return EffectPlan(rv, virt, b.clamped, Grid.EDGES, b.preampDb, limiter, loud, dpOn, eqStage, post, postOn, inGains, mbc,
                if (night) LimiterCfg.NIGHT else LimiterCfg.DEFAULT, b)
        }
    }
}

// ---------------------------------------------------------------- persistence

object ProfileJson {
    fun controls(c: ReverbControls) = JSONObject().put("size", c.size.toDouble()).put("decay", c.decay.toDouble()).put("wet", c.wet.toDouble())
        .put("pre", c.preDelay.toDouble()).put("damp", c.damping.toDouble()).put("dens", c.density.toDouble())
    fun controls(o: JSONObject) = ReverbControls(o.optDouble("size", .5).toFloat(), o.optDouble("decay", .5).toFloat(), o.optDouble("wet", .5).toFloat(),
        o.optDouble("pre", .2).toFloat(), o.optDouble("damp", .4).toFloat(), o.optDouble("dens", .8).toFloat())

    fun toJson(p: Profile): JSONObject {
        val s = p.space; val t = p.tone
        return JSONObject()
            .put("room", s.room.name).put("controls", controls(s.controls)).put("virtMode2", s.virtMode.name)
            .put("virtStrength", s.virtStrength.toDouble()).put("amount", s.amount).put("preset", s.presetId ?: JSONObject.NULL)
            .put("shape", t.shape.name).put("base", t.base.name).put("depth", t.depth).put("gains", JSONArray(t.gains.map { it.toDouble() }))
            .put("bass", t.bass).put("loudness", t.loudness).put("limiter", t.limiter)
            .put("bassFreq", t.bassFreq).put("target", t.target.name).put("bassTilt", t.bassTilt.toDouble()).put("trebleTilt", t.trebleTilt.toDouble())
            .put("balance", t.balance).put("warmth", t.warmth).put("dynBass", t.dynBass).put("dynamics", t.dynamics).put("night", t.night)
            .put("ddc", t.ddc?.let { d -> JSONObject().put("name", d.name).put("sr", d.sampleRate).put("sections", d.sections).put("gains", JSONArray(d.gains.map { it.toDouble() })).put("text", d.text) } ?: JSONObject.NULL)
            .put("style", p.style ?: JSONObject.NULL)
            .put("fx", FxJson.toJson(p.fx))
            .put("switches", JSONObject().put("space", p.switches.space).put("tone", p.switches.tone).put("reverb", p.switches.reverb).put("virtualizer", p.switches.virtualizer).put("eq", p.switches.eq).put("bass", p.switches.bass).put("loudness", p.switches.loudness)
                .put("autoeq", p.switches.autoeq).put("ddc", p.switches.ddc).put("comp", p.switches.comp).put("dynBass", p.switches.dynBass).put("warmth", p.switches.warmth)
                .put("crossfeed", p.switches.crossfeed).put("widen", p.switches.widen).put("convolver", p.switches.convolver))
            .put("capture", JSONObject().put("crossfeedMode", p.capture.crossfeedMode).put("widen", p.capture.widen).put("convolverFile", p.capture.convolverFile).put("trimDb", p.capture.trimDb.toDouble()).put("trimOn", p.capture.trimOn))
    }

    inline fun <reified E : Enum<E>> enumOr(name: String?, d: E): E = enumValues<E>().firstOrNull { it.name == name } ?: d

    fun fromJson(o: JSONObject): Profile {
        val g = o.optJSONArray("gains")?.let { a -> List(a.length()) { a.optDouble(it).toFloat() } }?.takeIf { it.size == 10 }
        val space = SpaceConfig(
            enumOr(o.optString("room"), RoomPreset.HALL), o.optJSONObject("controls")?.let { controls(it) } ?: RoomPreset.HALL.controls,
            enumOr(o.optString("virtMode2"), VirtMode.AUTO), o.optDouble("virtStrength", .85).toFloat(),
            o.optInt("amount", 68).coerceIn(0, 100), if (o.isNull("preset")) null else o.optString("preset", "concert"),
        )
        val tone = ToneConfig(
            enumOr(o.optString("shape"), EqShape.V), enumOr(o.optString("base"), EqShape.V), o.optInt("depth", 60).coerceIn(0, 100),
            g ?: EqMath.shapeGains(EqShape.V, 60), o.optInt("bass", 40).coerceIn(0, 100), o.optInt("loudness", 30).coerceIn(0, 100), o.optBoolean("limiter", true),
            o.optInt("bassFreq", Layers.BASS_FREQ_DEFAULT).coerceIn(Layers.BASS_FREQ_MIN, Layers.BASS_FREQ_MAX), enumOr(o.optString("target"), TargetCurve.OFF),
            o.optDouble("bassTilt", 0.0).toFloat().coerceIn(-Layers.TILT_MAX, Layers.TILT_MAX), o.optDouble("trebleTilt", 0.0).toFloat().coerceIn(-Layers.TILT_MAX, Layers.TILT_MAX),
            o.optInt("balance", 0).coerceIn(-100, 100), ddcFromJson(o.optJSONObject("ddc")), o.optInt("warmth", 0).coerceIn(0, 100), o.optInt("dynBass", 0).coerceIn(0, 100),
            o.optInt("dynamics", 0).coerceIn(0, 100), o.optBoolean("night", false),
        )
        val sw = o.optJSONObject("switches")?.let { j ->
            Switches(j.optBoolean("space", true), j.optBoolean("tone", true), j.optBoolean("reverb", true), j.optBoolean("virtualizer", true), j.optBoolean("eq", true), j.optBoolean("bass", true), j.optBoolean("loudness", true),
                j.optBoolean("autoeq", true), j.optBoolean("ddc", true), j.optBoolean("comp", true), j.optBoolean("dynBass", true), j.optBoolean("warmth", true),
                j.optBoolean("crossfeed", false), j.optBoolean("widen", false), j.optBoolean("convolver", false))
        } ?: Switches()
        val fx = o.optJSONObject("capture")?.let { j ->
            val trimDb = j.optDouble("trimDb", 0.0).toFloat().coerceIn(-30f, 0f)
            CaptureFx(j.optInt("crossfeedMode", 0).coerceIn(0, CROSSFEED_MODES.size - 1), j.optInt("widen", 60).coerceIn(0, 100),
                j.optString("convolverFile", ""), trimDb,
                // before 0.3.3.2 there was no switch and any cut was active
                j.optBoolean("trimOn", trimDb < 0f))
        } ?: CaptureFx()
        return Profile(space, tone, sw, if (o.isNull("style")) null else o.optString("style").takeIf { s -> EFFECT_STYLES.any { it.id == s } }, fx, FxJson.fromJson(o.optJSONObject("fx")))
    }

    fun ddcFromJson(o: JSONObject?): DdcData? {
        if (o == null) return null
        val a = o.optJSONArray("gains") ?: return null
        if (a.length() != Grid.N) return null
        return DdcData(o.optString("name", "DDC"), o.optInt("sr", 48000), o.optInt("sections", 0), List(a.length()) { a.optDouble(it).toFloat() }, o.optString("text", ""))
    }

    fun autoEq(p: AutoEqProfile): JSONObject = JSONObject().put("name", p.name).put("source", p.source).put("path", p.path).put("preamp", p.preampDb.toDouble()).put("edited", p.edited)
        .put("filters", JSONArray(p.filters.map { f -> JSONObject().put("type", f.type.name).put("fc", f.fc.toDouble()).put("gain", f.gainDb.toDouble()).put("q", f.q.toDouble()).put("on", f.enabled) }))

    fun autoEq(o: JSONObject): AutoEqProfile? {
        val a = o.optJSONArray("filters") ?: return null
        val fl = List(a.length()) { a.getJSONObject(it) }.map { f ->
            ParamFilter(enumOr(f.optString("type"), FilterType.PK), f.optDouble("fc", 1000.0).toFloat(), f.optDouble("gain", 0.0).toFloat(), f.optDouble("q", 1.0).toFloat(), f.optBoolean("on", true))
        }
        return AutoEqProfile(o.optString("name"), o.optString("source"), o.optString("path"), o.optDouble("preamp", 0.0).toFloat(), fl, o.optBoolean("edited", false))
    }
}

/** Little-endian parameter blobs for the EnvironmentalReverb effect (id first, then value). */
object ReverbWire {
    private fun i32(v: Int) = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.nativeOrder()).putInt(v).array()
    private fun i16(v: Int) = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.nativeOrder()).putShort(v.toShort()).array()
    /** (parameter index, id blob, value blob) for every supported parameter. */
    fun writes(p: ReverbParams): List<Triple<Int, ByteArray, ByteArray>> = listOf(
        0 to i16(p.roomMb), 1 to i16(p.roomHfMb), 2 to i32(p.decayMs), 3 to i16(p.decayHfRatio),
        4 to i16(p.reflectionsMb), 5 to i32(p.reflectionsDelayMs), 6 to i16(p.reverbMb), 7 to i32(p.reverbDelayMs),
        8 to i16(p.diffusion), 9 to i16(p.density),
    ).filter { it.first !in p.unsupported }.map { (i, v) -> Triple(i, i32(i), v) }
    fun i32Blob(v: Int) = i32(v)
    fun loudnessWrite(mb: Int) = i32(0) to i32(mb)
}
