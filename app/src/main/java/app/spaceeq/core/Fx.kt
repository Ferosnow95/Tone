package app.spaceeq.core

import org.json.JSONArray
import org.json.JSONObject

/*
 * Settings of the extra effects. Everything is off by default and belongs to a profile.
 * Parametric EQ and DDC also shape the system engine (as a sampled curve); the rest needs the capture engine.
 */

enum class PeqType(val label: String, val usesGain: Boolean) {
    PEAK("Peak", true), LOW_SHELF("Low shelf", true), HIGH_SHELF("High shelf", true),
    LOW_PASS("Low pass", false), HIGH_PASS("High pass", false), NOTCH("Notch", false),
}

enum class PeqChannel(val label: String) { BOTH("Both"), LEFT("Left"), RIGHT("Right") }

data class PeqBand(
    val type: PeqType = PeqType.PEAK, val freq: Float = 1000f, val gainDb: Float = 0f, val q: Float = 1f,
    val channel: PeqChannel = PeqChannel.BOTH, val on: Boolean = true,
) {
    fun clamped() = copy(freq = freq.fin(1000f).coerceIn(FREQ_MIN, FREQ_MAX), gainDb = gainDb.fin(0f).coerceIn(-GAIN_MAX, GAIN_MAX), q = q.fin(1f).coerceIn(Q_MIN, Q_MAX))
    companion object {
        const val FREQ_MIN = 20f; const val FREQ_MAX = 20000f; const val GAIN_MAX = 15f; const val Q_MIN = 0.1f; const val Q_MAX = 10f
    }
}

data class ParametricConfig(val on: Boolean = false, val bands: List<PeqBand> = emptyList()) {
    companion object { const val MAX_BANDS = 32 }
}

/** Seven-band compander; [gains] are the engine's own dynamic-range factors, 0 leaves a band alone. */
data class CompanderConfig(
    val on: Boolean = false,
    val timeConstant: Float = 0.22f,
    /** 0..4: very low to extreme. */
    val granularity: Int = 2,
    /** Time-frequency transform 0..3: uniform, wavelet, undersampling, time domain. */
    val resolution: Int = 0,
    val freqs: List<Float> = DEFAULT_FREQS,
    val gains: List<Float> = List(BANDS) { 0f },
) {
    companion object {
        const val BANDS = 7
        val DEFAULT_FREQS = listOf(95f, 200f, 400f, 800f, 1600f, 3400f, 7500f)
        const val TC_MIN = 0.06f; const val TC_MAX = 0.3f; const val GAIN_MAX = 1.2f
    }
}

data class TubeConfig(val on: Boolean = false, val driveDb: Float = 2f) { companion object { const val MIN = -3f; const val MAX = 12f } }

data class VirtualBassConfig(val on: Boolean = false, /** 0..100 */ val strength: Int = 25, val cutoffHz: Int = 85) {
    companion object { const val CUT_MIN = 60; const val CUT_MAX = 110 }
}

/** Volume-aware equal-loudness compensation (separate from the simple Loudness boost). */
data class DynLoudnessConfig(val on: Boolean = false, val referenceDb: Int = 80, /** 0..100 */ val strength: Int = 75) {
    companion object { const val REF_MIN = 65; const val REF_MAX = 90 }
}

/** Uses the thresholds saved for the current output. A listening preference aid, not a medical test or a hearing aid. */
data class HearingConfig(val on: Boolean = false, /** 0..100 */ val strength: Int = 50)

enum class SafetyMode(val label: String) { MONITOR("Monitor"), NUDGE("Remind me"), AUTO_GUARD("Auto guard") }

/** Levels and doses are estimates from the digital signal and an assumed headphone loudness. */
data class EarSafetyConfig(
    val on: Boolean = false, val mode: SafetyMode = SafetyMode.NUDGE, val spikeGuard: Boolean = true,
    val ceilingDba: Int = 82,
    /** Assumed level at full scale and full volume. */
    val maxSplDb: Int = 100,
    val skipSpeaker: Boolean = true,
) {
    companion object { const val CEIL_MIN = 65; const val CEIL_MAX = 100; const val SPL_MIN = 75; const val SPL_MAX = 130 }
}

/** One entry of the user's script stack. */
data class ScriptRef(val id: String, val on: Boolean = true)

/**
 * Depth surround, and up to [MAX_STACK] scripts that run after it in list order.
 * [values] maps a script id to the parameter values chosen for it.
 */
data class LiveProgConfig(
    val depthOn: Boolean = false,
    val stack: List<ScriptRef> = emptyList(),
    /** The Scripts card's own switch; the entries keep theirs while it is off. */
    val master: Boolean = true,
    val values: Map<String, Map<String, Float>> = emptyMap(),
) {
    val scriptsOn get() = master && stack.any { it.on }
    val full get() = stack.size >= MAX_STACK
    /** The ids of the user's scripts that run, in order. */
    val active get() = if (master) stack.filter { it.on }.map { it.id } else emptyList()

    /** What runs, by engine slot: 0 is Depth surround, the entry at position i has slot i + 1 whether or not the others are on. */
    fun slots(): Map<Int, String> = buildMap {
        if (depthOn) put(0, DEPTH)
        if (master) stack.forEachIndexed { i, r -> if (r.on) put(i + 1, r.id) }
    }

    fun depth(want: Boolean) = copy(depthOn = want)
    /** Switching the card on with every entry off switches them all on. */
    fun scripts(want: Boolean) = when {
        !want -> copy(master = false)
        stack.none { it.on } -> copy(master = true, stack = stack.map { it.copy(on = true) })
        else -> copy(master = true)
    }
    /** A script added from the picker runs. The same one is not added twice, and the stack holds three. */
    fun add(id: String) = if (id.isEmpty() || id == DEPTH || full || stack.any { it.id == id }) this else copy(stack = stack + ScriptRef(id), master = true)
    fun remove(id: String) = copy(stack = stack.filter { it.id != id })
    fun enable(id: String, on: Boolean) = copy(stack = stack.map { if (it.id == id) it.copy(on = on) else it }, master = master || on)
    /** Moves an entry [by] places, earlier when negative. */
    fun move(id: String, by: Int): LiveProgConfig {
        val from = stack.indexOfFirst { it.id == id }
        val to = (from + by).coerceIn(0, stack.lastIndex.coerceAtLeast(0))
        if (from < 0 || from == to) return this
        return copy(stack = stack.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    companion object {
        const val DEPTH = "builtin:depthsurround.eel"
        const val MAX_STACK = 3
    }
}

/** The engine's preset reverb instead of the system reverb, for captured apps. Uses the Reverb switch. */
data class ReverbEngineConfig(val preset: Int = 0, val useEngine: Boolean = false)

enum class IrMode(val label: String) { ORIGINAL("Original"), TRIM("Trim silence"), MINIMUM_PHASE("Minimum phase, trimmed") }

data class ConvolverOptions(val mode: IrMode = IrMode.ORIGINAL, val normalise: Boolean = false)

/** Engine reverb presets (the engine's numbers) with their names. */
val ENGINE_REVERBS: List<Pair<Int, String>> = listOf(
    20 to "Modern room", 19 to "Modern hall", 0 to "Default", 1 to "Small hall 1", 2 to "Small hall 2", 4 to "Medium hall",
    5 to "Large hall", 7 to "Small room 1", 8 to "Small room 2", 9 to "Medium room", 11 to "Large room",
    15 to "Plate high", 16 to "Plate low", 17 to "Long reverb 1", 18 to "Long reverb 2",
)

data class EffectsConfig(
    val parametric: ParametricConfig = ParametricConfig(),
    val compander: CompanderConfig = CompanderConfig(),
    val tube: TubeConfig = TubeConfig(),
    val virtualBass: VirtualBassConfig = VirtualBassConfig(),
    val loudness: DynLoudnessConfig = DynLoudnessConfig(),
    val hearing: HearingConfig = HearingConfig(),
    val earSafety: EarSafetyConfig = EarSafetyConfig(),
    val liveProg: LiveProgConfig = LiveProgConfig(),
    val reverb: ReverbEngineConfig = ReverbEngineConfig(),
    val convolver: ConvolverOptions = ConvolverOptions(),
)

internal fun Float.fin(d: Float) = if (isFinite()) this else d

object FxJson {
    private fun floats(l: List<Float>) = JSONArray(l.map { it.toDouble() })
    private fun floats(a: JSONArray?, n: Int, d: List<Float>): List<Float> =
        if (a == null || a.length() != n) d else List(n) { a.optDouble(it, d[it].toDouble()).toFloat().fin(d[it]) }

    fun toJson(c: EffectsConfig): JSONObject = JSONObject()
        .put("peq", JSONObject().put("on", c.parametric.on).put("bands", JSONArray(c.parametric.bands.map { b ->
            JSONObject().put("type", b.type.name).put("f", b.freq.toDouble()).put("g", b.gainDb.toDouble()).put("q", b.q.toDouble()).put("ch", b.channel.name).put("on", b.on)
        })))
        .put("comp", c.compander.let { JSONObject().put("on", it.on).put("tc", it.timeConstant.toDouble()).put("gran", it.granularity).put("res", it.resolution).put("freqs", floats(it.freqs)).put("gains", floats(it.gains)) })
        .put("tube", JSONObject().put("on", c.tube.on).put("drive", c.tube.driveDb.toDouble()))
        .put("vbass", JSONObject().put("on", c.virtualBass.on).put("strength", c.virtualBass.strength).put("cutoff", c.virtualBass.cutoffHz))
        .put("loud", JSONObject().put("on", c.loudness.on).put("ref", c.loudness.referenceDb).put("strength", c.loudness.strength))
        .put("hearing", JSONObject().put("on", c.hearing.on).put("strength", c.hearing.strength))
        .put("safety", c.earSafety.let { JSONObject().put("on", it.on).put("mode", it.mode.name).put("spike", it.spikeGuard).put("ceil", it.ceilingDba).put("spl", it.maxSplDb).put("skipSpeaker", it.skipSpeaker) })
        .put("liveprog", JSONObject().put("depth", c.liveProg.depthOn).put("master", c.liveProg.master)
            .put("stack", JSONArray(c.liveProg.stack.map { JSONObject().put("id", it.id).put("on", it.on) })).put("values", JSONObject().also { o ->
            for ((id, m) in c.liveProg.values) o.put(id, JSONObject().also { v -> m.forEach { (k, x) -> v.put(k, x.toDouble()) } })
        }))
        .put("reverb", JSONObject().put("engine", c.reverb.useEngine).put("preset", c.reverb.preset))
        .put("ir", JSONObject().put("mode", c.convolver.mode.name).put("norm", c.convolver.normalise))

    private fun liveProg(l: JSONObject, values: Map<String, Map<String, Float>>): LiveProgConfig {
        val a = l.optJSONArray("stack")
        if (a != null) {
            var c = LiveProgConfig(l.optBoolean("depth", false), values = values)
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val id = e.optString("id", "")
                c = c.add(id).enable(id, e.optBoolean("on", false))
            }
            return c.copy(master = l.optBoolean("master", true))
        }
        // 0.3.2: one slot, holding either Depth surround or the chosen script
        val on = l.optBoolean("on", false)
        val script = l.optString("script", "")
        val depth = on && script == LiveProgConfig.DEPTH
        val picked = l.optString("picked", "").ifEmpty { script }.takeIf { it != LiveProgConfig.DEPTH }.orEmpty()
        val stack = if (picked.isEmpty()) emptyList() else listOf(ScriptRef(picked, on && script == picked))
        return LiveProgConfig(depth, stack, values = values)
    }

    fun fromJson(o: JSONObject?): EffectsConfig {
        if (o == null) return EffectsConfig()
        fun sub(k: String) = o.optJSONObject(k) ?: JSONObject()
        val peq = sub("peq").let { p ->
            val a = p.optJSONArray("bands")
            val bands = if (a == null) emptyList() else List(minOf(a.length(), ParametricConfig.MAX_BANDS)) { a.optJSONObject(it) ?: JSONObject() }.map { b ->
                PeqBand(ProfileJson.enumOr(b.optString("type"), PeqType.PEAK), b.optDouble("f", 1000.0).toFloat(), b.optDouble("g", 0.0).toFloat(),
                    b.optDouble("q", 1.0).toFloat(), ProfileJson.enumOr(b.optString("ch"), PeqChannel.BOTH), b.optBoolean("on", true)).clamped()
            }
            ParametricConfig(p.optBoolean("on", false), bands)
        }
        val comp = sub("comp").let {
            CompanderConfig(it.optBoolean("on", false), it.optDouble("tc", .22).toFloat().fin(.22f).coerceIn(CompanderConfig.TC_MIN, CompanderConfig.TC_MAX),
                it.optInt("gran", 2).coerceIn(0, 4), it.optInt("res", 0).coerceIn(0, 3),
                floats(it.optJSONArray("freqs"), CompanderConfig.BANDS, CompanderConfig.DEFAULT_FREQS),
                floats(it.optJSONArray("gains"), CompanderConfig.BANDS, List(CompanderConfig.BANDS) { 0f }).map { g -> g.coerceIn(-CompanderConfig.GAIN_MAX, CompanderConfig.GAIN_MAX) })
        }
        val tube = sub("tube").let { TubeConfig(it.optBoolean("on", false), it.optDouble("drive", 2.0).toFloat().fin(2f).coerceIn(TubeConfig.MIN, TubeConfig.MAX)) }
        val vb = sub("vbass").let { VirtualBassConfig(it.optBoolean("on", false), it.optInt("strength", 25).coerceIn(0, 100), it.optInt("cutoff", 85).coerceIn(VirtualBassConfig.CUT_MIN, VirtualBassConfig.CUT_MAX)) }
        val loud = sub("loud").let { DynLoudnessConfig(it.optBoolean("on", false), it.optInt("ref", 80).coerceIn(DynLoudnessConfig.REF_MIN, DynLoudnessConfig.REF_MAX), it.optInt("strength", 75).coerceIn(0, 100)) }
        val hear = sub("hearing").let { HearingConfig(it.optBoolean("on", false), it.optInt("strength", 50).coerceIn(0, 100)) }
        val safe = sub("safety").let {
            EarSafetyConfig(it.optBoolean("on", false), ProfileJson.enumOr(it.optString("mode"), SafetyMode.NUDGE), it.optBoolean("spike", true),
                it.optInt("ceil", 82).coerceIn(EarSafetyConfig.CEIL_MIN, EarSafetyConfig.CEIL_MAX), it.optInt("spl", 100).coerceIn(EarSafetyConfig.SPL_MIN, EarSafetyConfig.SPL_MAX), it.optBoolean("skipSpeaker", true))
        }
        val live = sub("liveprog").let { l ->
            val values = LinkedHashMap<String, Map<String, Float>>()
            l.optJSONObject("values")?.let { v ->
                for (id in v.keys()) { val m = v.optJSONObject(id) ?: continue; values[id] = m.keys().asSequence().associateWith { m.optDouble(it, 0.0).toFloat().fin(0f) } }
            }
            liveProg(l, values)
        }
        val rv = sub("reverb").let { r -> ReverbEngineConfig(r.optInt("preset", 0).let { p -> if (ENGINE_REVERBS.any { it.first == p }) p else 0 }, r.optBoolean("engine", false)) }
        val ir = sub("ir").let { ConvolverOptions(ProfileJson.enumOr(it.optString("mode"), IrMode.ORIGINAL), it.optBoolean("norm", false)) }
        return EffectsConfig(peq, comp, tube, vb, loud, hear, safe, live, rv, ir)
    }
}
