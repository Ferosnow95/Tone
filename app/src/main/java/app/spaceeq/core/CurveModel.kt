package app.spaceeq.core

import kotlin.math.max

/** Reverb drawn next to (not as part of) the EQ curve: [hfDamp] 0..1 is how far the tail's top end is rolled off, [halo] 0..1 the wet level scaled by decay. */
data class ReverbOverlay(val hfDamp: Float, val halo: Float)

/**
 * What the docked graph shows: the total pre-EQ + post-EQ response with the preamp, in dB on [Grid], the layers that
 * make it up, and the space effects as labelled overlays (they do not change the steady-state response).
 */
class CurveData(val total: FloatArray, val layers: List<Pair<String, FloatArray>>, val preampDb: Float, val reverb: ReverbOverlay?, val virtLabel: String?) {
    companion object { val EMPTY = CurveData(Grid.zeros(), emptyList(), 0f, null, null) }
}

object CurveModel {
    fun build(plan: EffectPlan): CurveData {
        val total = FloatArray(Grid.N) { i ->
            (if (plan.eqStageOn) plan.eqGains[i] else 0f) + (if (plan.postStageOn) plan.postGains[i] else 0f) + plan.preampDb
        }
        val b = plan.breakdown
        val layers = ArrayList<Pair<String, FloatArray>>()
        fun add(n: String, a: FloatArray?) { if (a != null && a.any { it != 0f }) layers += n to a }
        if (plan.eqStageOn && b != null) {
            add("EQ", b.user); add("Bass", b.bass); add("AutoEQ", b.autoEq)
            add("Target", FloatArray(Grid.N) { b.target[it] + b.tilt[it] }); add("DDC", b.ddc); add("Parametric", b.parametric)
        }
        if (plan.postStageOn) add("Warmth", plan.postGains)
        val rv = plan.reverb?.let { ReverbOverlay(hfDamp(it.roomHfMb), halo(it)) }
        val virt = plan.virt?.let { "Virtualizer ${if (it.binaural) "binaural" else "speaker"} ${it.strength / 10}%" }
        return CurveData(total, layers, plan.preampDb, rv, virt)
    }

    fun hfDamp(roomHfMb: Int) = (-roomHfMb / 4000f).coerceIn(0f, 1f)
    fun halo(p: ReverbParams): Float {
        val wet = ((p.reverbMb + 6000) / 6000f).coerceIn(0f, 1f)
        val decay = ((p.decayMs - 300) / 6700f).coerceIn(0f, 1f)
        return wet * (0.4f + 0.6f * decay)
    }
    /** Peak absolute value, to pick the vertical scale. */
    fun range(c: CurveData) = max(6f, c.total.maxOf { kotlin.math.abs(it) }).let { if (it <= 12f) 12f else if (it <= 18f) 18f else 24f }
}
