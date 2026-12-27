package app.spaceeq.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * A draggable point of the live graph. [freq] is fixed for the ten graphic bands; parametric points can later move
 * it and set [q].
 */
data class GraphPoint(val index: Int, val freq: Float, val gainDb: Float, val q: Float? = null)

object GraphMath {
    const val LO_HZ = 20f
    const val HI_HZ = 20000f
    private val SPAN = ln(HI_HZ / LO_HZ)

    fun points(gains: List<Float>): List<GraphPoint> = List(minOf(gains.size, EqMath.FREQS.size)) { GraphPoint(it, EqMath.FREQS[it], gains[it]) }

    fun xFraction(f: Float): Float = ln(f / LO_HZ) / SPAN
    fun freqAt(x: Float): Float = LO_HZ * (HI_HZ / LO_HZ).pow(x)
    /** 0 is the top of the graph, which spans plus and minus [range] dB. */
    fun yFraction(db: Float, range: Float): Float = .5f - db / (2f * range)
    fun dbAt(y: Float, range: Float): Float = (.5f - y) * 2f * range

    /** The vertical scale: 15 dB unless the response needs more. */
    fun range(total: FloatArray): Float = if (total.maxOf { abs(it) } <= 14.5f) 15f else 24f

    /** The combined response at [f], interpolated on a log frequency axis over the band grid; flat beyond its ends. */
    fun responseAt(total: FloatArray, f: Float): Float {
        val c = Grid.CENTERS
        if (f <= c[0]) return total[0]
        if (f >= c[c.size - 1]) return total[c.size - 1]
        var i = 0
        while (c[i + 1] < f) i++
        val t = ln(f / c[i]) / ln(c[i + 1] / c[i])
        return total[i] + (total[i + 1] - total[i]) * t
    }

    /**
     * The point under a touch: its square touch area of half size [half] must contain the touch; where areas overlap
     * the nearest point wins. -1 when none.
     */
    fun hit(xs: FloatArray, ys: FloatArray, x: Float, y: Float, half: Float): Int {
        var best = -1; var bd = Float.MAX_VALUE
        for (i in xs.indices) {
            val dx = x - xs[i]; val dy = y - ys[i]
            if (abs(dx) > half || abs(dy) > half) continue
            val d = dx * dx + dy * dy
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    /** Gain of a dragged point: where it started plus how far the finger moved, in dB, snapped and clamped. */
    fun dragGain(startGain: Float, startDb: Float, nowDb: Float): Float = EqMath.clampGain(startGain + nowDb - startDb)
}
