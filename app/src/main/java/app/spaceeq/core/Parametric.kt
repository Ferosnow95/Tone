package app.spaceeq.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Coefficients and responses of the parametric EQ. Captured apps run exactly these filters. */
object Parametric {
    /** b0, b1, b2, a1, a2 (normalised, H = B(z) / (1 + a1 z^-1 + a2 z^-2)), RBJ cookbook. */
    fun coeffs(b: PeqBand, fs: Double = Biquad.FS): DoubleArray {
        val c = b.clamped()
        when (c.type) {
            PeqType.PEAK -> return Biquad.coeffs(FilterType.PK, c.freq, c.gainDb, c.q, fs)
            PeqType.LOW_SHELF -> return Biquad.coeffs(FilterType.LSC, c.freq, c.gainDb, c.q, fs)
            PeqType.HIGH_SHELF -> return Biquad.coeffs(FilterType.HSC, c.freq, c.gainDb, c.q, fs)
            else -> Unit
        }
        val w0 = 2 * PI * c.freq.coerceAtMost((fs / 2.2).toFloat()) / fs
        val cw = cos(w0); val alpha = sin(w0) / (2 * c.q)
        val a0 = 1 + alpha
        val (b0, b1, b2) = when (c.type) {
            PeqType.LOW_PASS -> Triple((1 - cw) / 2, 1 - cw, (1 - cw) / 2)
            PeqType.HIGH_PASS -> Triple((1 + cw) / 2, -(1 + cw), (1 + cw) / 2)
            else -> Triple(1.0, -2 * cw, 1.0)
        }
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, -2 * cw / a0, (1 - alpha) / a0)
    }

    /** The bands that change anything on [left] or right. */
    fun active(c: ParametricConfig, left: Boolean): List<PeqBand> = c.bands.take(ParametricConfig.MAX_BANDS).filter {
        it.on && (!it.type.usesGain || abs(it.gainDb) > 1e-3f) &&
            (it.channel == PeqChannel.BOTH || it.channel == if (left) PeqChannel.LEFT else PeqChannel.RIGHT)
    }

    /** Magnitude in dB of one channel at [f]; the curve to draw. */
    fun responseDb(c: ParametricConfig, f: Float, left: Boolean, fs: Double = Biquad.FS): Float {
        var s = 0f
        for (b in active(c, left)) s += Biquad.magDb(coeffs(b, fs), f, fs)
        return s
    }

    /** Both channels averaged, sampled onto the 30 bands, for apps on system effects. */
    fun toGrid(c: ParametricConfig): FloatArray {
        val l = active(c, true).map { coeffs(it) }; val r = active(c, false).map { coeffs(it) }
        if (l.isEmpty() && r.isEmpty()) return Grid.zeros()
        return Grid.bandAverage { f ->
            var s = 0f
            for (k in l) s += Biquad.magDb(k, f)
            for (k in r) s += Biquad.magDb(k, f)
            (s / 2f).coerceIn(-60f, 60f)
        }
    }

    /**
     * The ten graphic bands as peak filters. Neighbouring peaks overlap, so the gains are solved until the summed
     * response matches the sliders at the ten centres.
     */
    fun fromGraphic(gains: List<Float>): List<PeqBand> {
        val q = 1.41f
        val g = FloatArray(10) { gains.getOrElse(it) { 0f } }
        val want = g.copyOf()
        fun bands() = List(10) { PeqBand(PeqType.PEAK, EqMath.FREQS[it], g[it], q) }
        repeat(30) {
            for (i in 0 until 10) {
                val got = responseDb(ParametricConfig(true, bands()), EqMath.FREQS[i], true)
                g[i] = (g[i] + (want[i] - got)).coerceIn(-PeqBand.GAIN_MAX, PeqBand.GAIN_MAX)
            }
        }
        return bands().map { it.copy(gainDb = Math.round(it.gainDb * 100) / 100f) }
    }
}
