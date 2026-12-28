package app.spaceeq.capture

import app.spaceeq.core.AutoEqProfile
import app.spaceeq.core.Biquad
import app.spaceeq.core.CompanderConfig
import app.spaceeq.core.DdcData
import app.spaceeq.core.EarSafetyConfig
import app.spaceeq.core.EelParser
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.FxId
import app.spaceeq.core.FxState
import app.spaceeq.core.FxStatus
import app.spaceeq.core.Hearing
import app.spaceeq.core.HearingResult
import app.spaceeq.core.IrMode
import app.spaceeq.core.Parametric
import app.spaceeq.core.Profile
import app.spaceeq.core.SafetyMode

/** What a plan needs besides the profile. */
data class FxEnv(
    val autoEq: AutoEqProfile? = null,
    val ddc: DdcData? = null,
    /** Saved hearing match result for the current output. */
    val hearing: HearingResult? = null,
    /** Text of the profile's LiveProg script, null when it cannot be read. */
    val script: String? = null,
    val speaker: Boolean = false,
)

data class VbassPlan(val strength: Float, val cutoffHz: Float)
data class LoudPlan(val referenceDb: Double, val strength: Double)
data class SafetyPlan(val autoGuard: Boolean, val spikeGuard: Boolean, val maxSplDb: Double, val ceilingDba: Double, val paused: Boolean)
data class ScriptPlan(val id: String, val text: String)

/** The extra effects of a plan; null or empty means off. Compared by value to find what changed. */
data class FxPlan(
    /** Filters run in Kotlin ahead of the engine, per channel: AutoEQ profile, parametric bands, hearing match. */
    val left: List<List<Double>> = emptyList(), val right: List<List<Double>> = emptyList(),
    val ddc: String? = null,
    val compander: CompanderConfig? = null,
    /** Drive in dB. */
    val tube: Float? = null,
    val virtualBass: VbassPlan? = null,
    val loudness: LoudPlan? = null,
    /** The filters include the hearing match, respectively the parametric EQ. */
    val hearing: Boolean = false, val parametric: Boolean = false,
    val safety: SafetyPlan? = null,
    val liveProg: ScriptPlan? = null,
    val reverbPreset: Int? = null,
    val irMode: IrMode = IrMode.ORIGINAL, val irNormalise: Boolean = false,
    /** Effects that are wanted but cannot run, with the reason. */
    val notes: Map<FxId, FxState> = emptyMap(),
) {
    /** Which of the engine's equalisers the layers moved out of the graphic EQ. */
    data class Built(val fx: FxPlan, val exactAutoEq: Boolean, val exactParametric: Boolean, val exactDdc: Boolean)

    companion object {
        fun build(p: Profile, plan: EffectPlan, env: FxEnv): Built {
            val sw = p.switches; val c = p.fx
            val b = plan.breakdown
            val left = ArrayList<List<Double>>(); val right = ArrayList<List<Double>>()

            // AutoEQ: the profile's own filters are exact where the graphic EQ only has third-octave steps
            val auto = env.autoEq?.takeIf { b != null && sw.autoEqOn && b.autoEq.any { it != 0f } }
            auto?.filters?.filter { it.enabled && it.gainDb != 0f }?.forEach {
                val k = Biquad.coeffs(it.type, it.fc, it.gainDb, it.q).toList()
                left += k; right += k
            }
            val para = sw.tone && c.parametric.on
            if (para) {
                Parametric.active(c.parametric, true).forEach { left += Parametric.coeffs(it).toList() }
                Parametric.active(c.parametric, false).forEach { right += Parametric.coeffs(it).toList() }
            }

            val notes = LinkedHashMap<FxId, FxState>()
            val ddcData = (env.ddc ?: p.tone.ddc)?.takeIf { sw.ddcOn }
            val ddcBlock = ddcData?.text?.takeIf { it.isNotEmpty() }?.let { FxStatus.blockedReason(FxId.DDC, it.hashCode()) }
            val ddc = ddcData?.text?.takeIf { it.isNotEmpty() && ddcBlock == null }
            if (ddcData != null && ddc == null) notes[FxId.DDC] = ddcBlock?.let { FxState.Failed(it) } ?: FxState.Unavailable("using the sampled curve for this file")

            val tone = sw.tone
            val comp = c.compander.takeIf { tone && it.on }
            val tube = c.tube.driveDb.takeIf { tone && c.tube.on }
            val vb = c.virtualBass.takeIf { tone && it.on && it.strength > 0 }?.let { VbassPlan(it.strength / 100f, it.cutoffHz.toFloat()) }
            val loud = c.loudness.takeIf { tone && it.on && it.strength > 0 }?.let { LoudPlan(it.referenceDb.toDouble(), it.strength / 100.0) }
            val hear = env.hearing?.takeIf { tone && c.hearing.on && c.hearing.strength > 0 && !env.speaker }
            if (hear != null) Hearing.filters(hear, c.hearing.strength / 100f).let { (l, r) ->
                l.forEach { left += it.toList() }; r.forEach { right += it.toList() }
            }
            if (tone && c.hearing.on && env.hearing == null) notes[FxId.HEARING] = FxState.Unavailable("no hearing test saved for this output")
            val safety = c.earSafety.takeIf { it.on }?.let { safety(it, env.speaker) }
            var live: ScriptPlan? = null
            val l = c.liveProg
            if (l.on && l.script.isNotEmpty()) {
                val text = env.script?.let { apply(it, l.values[l.script].orEmpty()) }
                val why = text?.let { FxStatus.blockedReason(FxId.LIVEPROG, it.hashCode()) }
                when {
                    text == null -> notes[FxId.LIVEPROG] = FxState.Unavailable("the script cannot be read")
                    why != null -> notes[FxId.LIVEPROG] = FxState.Failed(why)
                    else -> live = ScriptPlan(l.script, text)
                }
            }
            val reverb = c.reverb.preset.takeIf { c.reverb.useEngine && sw.reverbOn && p.space.amount > 0 }

            return Built(
                FxPlan(left, right, ddc, comp, tube, vb, loud, hear != null, para && c.parametric.bands.isNotEmpty(), safety, live, reverb, c.convolver.mode, c.convolver.normalise, notes),
                auto != null, para, ddc != null,
            )
        }

        private var memo: Triple<String, Map<String, Float>, String>? = null

        /** The plan is rebuilt on every tick, so the script is only rewritten when it or its values change. */
        @Synchronized private fun apply(text: String, values: Map<String, Float>): String {
            memo?.let { if (it.first == text && it.second == values) return it.third }
            return EelParser.apply(text, values).also { memo = Triple(text, values, it) }
        }

        private fun safety(c: EarSafetyConfig, speaker: Boolean) = SafetyPlan(
            c.mode == SafetyMode.AUTO_GUARD, c.spikeGuard, c.maxSplDb.toDouble(), c.ceilingDba.toDouble(), c.skipSpeaker && speaker,
        )
    }
}
