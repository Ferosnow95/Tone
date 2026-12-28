package app.spaceeq.capture

import app.spaceeq.core.EffectPlan
import app.spaceeq.core.EqLayers
import app.spaceeq.core.Grid
import app.spaceeq.core.LimiterCfg
import app.spaceeq.core.Profile
import java.util.Locale

/** The current sound mapped onto the capture engine: what libjamesdsp does and what stays an effect on the output session. */
data class CapturePlan(
    /** "GraphicEQ: f g; ..." for the native equalizer, null when no EQ layer is active. */
    val graphicEq: String?,
    /** Gain before the native call: preamp, balance and the meter trim. */
    val gainLeftDb: Float, val gainRightDb: Float,
    /** Native post gain (loudness). */
    val postGainDb: Float,
    val limiterThresholdDb: Float, val limiterReleaseMs: Float, val truePeak: Boolean,
    val crossfeedMode: Int?, val widen: Int?, val convolverFile: String?,
    /** Effects for the output session (reverb, virtualizer, dynamics and their guard limiter), null when none is on. */
    val session: EffectPlan?,
    /** libjamesdsp reverb preset, used when no Android reverb attaches to the output session. */
    val nativeReverb: Int? = null,
    val fx: FxPlan = FxPlan(),
) {
    companion object {
        /** The native limiter cannot be removed; with the limiter off it only catches overs. */
        const val OPEN_THRESHOLD_DB = 0f
        const val OPEN_RELEASE_MS = 60f

        fun build(p: Profile, plan: EffectPlan, env: FxEnv = FxEnv()): CapturePlan {
            val built = FxPlan.build(p, plan, env)
            val sum = FloatArray(Grid.N)
            if (plan.eqStageOn) eqLayers(plan, built).copyInto(sum)
            if (plan.postStageOn) for (i in sum.indices) sum[i] += plan.postGains[i]
            val eq = if (sum.all { it == 0f }) null else graphicEq(sum)

            val lim = plan.limiterCfg
            val post = ((plan.loudnessMb ?: 0) / 100f + if (plan.limiter) lim.postGainDb else 0f).coerceIn(-15f, 15f)
            // the engine's own reverb replaces the system one for captured audio
            val reverb = plan.reverb.takeIf { built.fx.reverbPreset == null }
            val anySession = reverb != null || plan.virt != null || plan.mbc.on
            val session = if (!anySession) null else EffectPlan(
                reverb, plan.virt, Grid.zeros(), Grid.EDGES, 0f, true, null,
                dpOn = true, eqStageOn = false, postGains = Grid.zeros(), postStageOn = false,
                inputGainsDb = floatArrayOf(0f, 0f), mbc = plan.mbc,
                limiterCfg = LimiterCfg(lim.attackMs, lim.releaseMs, lim.ratio, lim.thresholdDb, 0f),
            )
            val sw = p.switches
            return CapturePlan(
                eq, plan.inputGainsDb[0] + p.capture.trimDb, plan.inputGainsDb[1] + p.capture.trimDb, post,
                if (plan.limiter) lim.thresholdDb else OPEN_THRESHOLD_DB, if (plan.limiter) lim.releaseMs else OPEN_RELEASE_MS, plan.limiter,
                p.capture.crossfeedMode.takeIf { sw.crossfeedOn },
                p.capture.widen.takeIf { sw.widenOn && it > 0 },
                p.capture.convolverFile.takeIf { sw.convolverOn && it.isNotEmpty() },
                session,
                fx = built.fx,
            )
        }

        /** The graphic EQ without the layers that run as exact filters instead. */
        private fun eqLayers(plan: EffectPlan, built: FxPlan.Built): FloatArray {
            val b = plan.breakdown
            if (b == null || !(built.exactAutoEq || built.exactParametric || built.exactDdc)) return plan.eqGains
            return FloatArray(Grid.N) {
                var v = b.sum[it]
                if (built.exactAutoEq) v -= b.autoEq[it]
                if (built.exactParametric) v -= b.parametric[it]
                if (built.exactDdc) v -= b.ddc[it]
                v.coerceIn(EqLayers.MIN_DB, EqLayers.MAX_DB).let { g -> if (kotlin.math.abs(g) < 1e-3f) 0f else g }
            }
        }

        fun graphicEq(gains: FloatArray): String = buildString {
            append("GraphicEQ: ")
            for (i in gains.indices) append(String.format(Locale.US, "%.1f %.2f; ", Grid.CENTERS[i], gains[i]))
        }
    }
}
