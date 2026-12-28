package app.spaceeq.capture

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Level normalisation of impulse responses: the loudest frequency of the loudest channel ends up at 0 dB. */
object IrNorm {
    private const val MAX_POINTS = 1 shl 20

    /** Scales interleaved [ir] in place and returns the gain used. */
    fun normalise(ir: FloatArray, channels: Int, frames: Int): Float {
        if (channels <= 0 || frames <= 0 || channels.toLong() * frames > ir.size) return 1f
        var n = 1024
        while (n < frames && n < MAX_POINTS) n *= 2
        // at least twice the length, so peaks between the points are not missed
        if (n < MAX_POINTS) n *= 2
        val re = DoubleArray(n); val im = DoubleArray(n)
        var peak = 0.0
        for (ch in 0 until channels) {
            re.fill(0.0); im.fill(0.0)
            for (f in 0 until minOf(frames, n)) re[f] = ir[f * channels + ch].toDouble()
            fft(re, im)
            for (i in 0..n / 2) peak = maxOf(peak, re[i] * re[i] + im[i] * im[i])
        }
        if (!(peak > 1e-20) || peak.isInfinite()) return 1f
        val g = (1.0 / sqrt(peak)).toFloat()
        for (i in 0 until channels * frames) ir[i] *= g
        return g
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { re[i] = re[j].also { re[j] = re[i] }; im[i] = im[j].also { im[j] = im[i] } }
        }
        var len = 2
        while (len <= n) {
            val a = -2 * PI / len; val wr = cos(a); val wi = sin(a)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val p = i + k; val q = p + len / 2
                    val tr = re[q] * cr - im[q] * ci; val ti = re[q] * ci + im[q] * cr
                    re[q] = re[p] - tr; im[q] = im[p] - ti
                    re[p] += tr; im[p] += ti
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len *= 2
        }
    }
}
