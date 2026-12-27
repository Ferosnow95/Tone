package app.spaceeq.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Single-producer ring of mono samples. The audio thread writes without allocating or locking; a reader copies the
 * newest samples. The capacity is several times what a reader takes, so a copy is not overtaken by the writer.
 */
class SpectrumRing(capacity: Int) {
    init { require(capacity > 0 && capacity and (capacity - 1) == 0) { "capacity must be a power of two" } }
    private val buf = FloatArray(capacity)
    private val mask = capacity - 1
    /** Samples written so far; published after the samples themselves. */
    @Volatile var written = 0L
        private set

    fun writeStereo(interleaved: FloatArray, frames: Int) {
        var w = written
        for (i in 0 until frames) {
            buf[w.toInt() and mask] = (interleaved[2 * i] + interleaved[2 * i + 1]) * .5f
            w++
        }
        written = w
    }

    /** Fills [out] with the newest samples, zero padded at the start while fewer have been written. */
    fun latest(out: FloatArray) {
        val end = written
        val start = end - out.size
        for (i in out.indices) {
            val at = start + i
            out[i] = if (at < 0) 0f else buf[at.toInt() and mask]
        }
    }
}

/** Where the engines leave audio for the graph. Read-only taps: nothing here feeds back into the sound. */
object SpectrumTap {
    val ring = SpectrumRing(16384)
    private val viewers = java.util.concurrent.atomic.AtomicInteger()
    val wanted: Boolean get() = viewers.get() > 0
    fun acquire() { viewers.incrementAndGet() }
    fun release() { viewers.decrementAndGet() }

    /** Newest Visualizer FFT (system engine). */
    val visualizer = ByteArray(1024)
    @Volatile var visualizerRate = 48000
        private set
    @Volatile var visualizerAt = 0L
        private set

    fun offerVisualizer(fft: ByteArray, sampleRate: Int, now: Long) {
        if (!wanted) return
        fft.copyInto(visualizer, 0, 0, minOf(fft.size, visualizer.size))
        visualizerRate = sampleRate; visualizerAt = now
    }
}

/** Hann-windowed radix-2 FFT giving the amplitude per bin; a full-scale sine reads about 1. Nothing is allocated per call. */
class SpectrumFft(val size: Int = 4096) {
    init { require(size >= 4 && size and (size - 1) == 0) { "size must be a power of two" } }
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
    private val cosT = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sinT = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
    private val reversed = IntArray(size) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(size)) }
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    val magnitudes = FloatArray(size / 2 + 1)

    fun analyze(samples: FloatArray): FloatArray {
        for (i in 0 until size) { val j = reversed[i]; re[j] = samples[i] * window[i]; im[j] = 0f }
        var len = 2
        while (len <= size) {
            val half = len / 2; val step = size / len
            var start = 0
            while (start < size) {
                for (k in 0 until half) {
                    val c = cosT[k * step]; val s = sinT[k * step]
                    val a = start + k; val b = a + half
                    val tr = re[b] * c + im[b] * s
                    val ti = im[b] * c - re[b] * s
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += len
            }
            len *= 2
        }
        // the Hann window halves the amplitude, and a sine is split over two halves of the transform
        for (k in magnitudes.indices) magnitudes[k] = hypot(re[k], im[k]) * 4f / size
        return magnitudes
    }
}

/**
 * Turns FFT bin amplitudes into log-spaced band levels 0..1. A band holding bins takes the loudest of them; where the
 * bins are coarser than the band the level is interpolated between the two neighbours. A 3 dB per octave tilt keeps
 * music from leaning on the low end.
 */
object SpectrumBands {
    const val COUNT = 56
    const val LO_HZ = 20f
    const val HI_HZ = 20000f
    const val FLOOR_DB = -72f
    const val CEIL_DB = -9f

    fun edge(i: Int): Float = LO_HZ * (HI_HZ / LO_HZ).pow(i / COUNT.toFloat())
    private val EDGES = FloatArray(COUNT + 1) { edge(it) }
    private val TILT_DB = FloatArray(COUNT) { 3f * (ln(kotlin.math.sqrt(edge(it) * edge(it + 1)) / 1000f) / ln(2f)) }
    fun bandOf(hz: Float): Int = (ln(hz / LO_HZ) / ln(HI_HZ / LO_HZ) * COUNT).toInt().coerceIn(0, COUNT - 1)

    fun map(magnitudes: FloatArray, binHz: Float, out: FloatArray) {
        val last = magnitudes.size - 1
        for (b in 0 until COUNT) {
            val first = kotlin.math.ceil(EDGES[b] / binHz).toInt()
            val end = kotlin.math.ceil(EDGES[b + 1] / binHz).toInt()
            var amp = 0f
            if (end > first) {
                for (k in first until minOf(end, last + 1)) if (magnitudes[k] > amp) amp = magnitudes[k]
            } else {
                val at = kotlin.math.sqrt(EDGES[b] * EDGES[b + 1]) / binHz
                val k = at.toInt()
                if (k < last) amp = magnitudes[k] + (magnitudes[k + 1] - magnitudes[k]) * (at - k)
            }
            out[b] = if (amp <= 1e-7f) 0f else ((20f * log10(amp) + TILT_DB[b] - FLOOR_DB) / (CEIL_DB - FLOOR_DB)).coerceIn(0f, 1f)
        }
    }

    /** The Android Visualizer's packed FFT: [DC, Nyquist, re1, im1, ...] as signed bytes. [out] holds fft.size / 2 + 1 bins. */
    fun visualizerMagnitudes(fft: ByteArray, out: FloatArray) {
        val half = fft.size / 2
        out[0] = kotlin.math.abs(fft[0].toInt()) / 128f
        out[half] = kotlin.math.abs(fft[1].toInt()) / 128f
        for (k in 1 until half) out[k] = hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat()) / 128f
    }
}

/** Display-rate smoothing of the band levels with a falling peak marker. */
class SpectrumSmoother(bands: Int = SpectrumBands.COUNT) {
    val level = FloatArray(bands)
    val peak = FloatArray(bands)

    /** [speed] 1..10. Returns false once nothing is visibly moving. */
    fun step(target: FloatArray, dt: Float, speed: Int): Boolean {
        val k = 1f - exp(-dt * speed * 4f)
        var moving = false
        for (i in level.indices) {
            val before = level[i]; val peakBefore = peak[i]
            var v = before + (target[i] - before) * (if (target[i] > before) minOf(1f, k * 2.2f) else k)
            if (v < .002f && target[i] == 0f) v = 0f
            level[i] = v
            peak[i] = maxOf(v, peakBefore - dt * .22f)
            if (kotlin.math.abs(v - before) > .0005f || kotlin.math.abs(peak[i] - peakBefore) > .0005f) moving = true
        }
        return moving
    }

    fun snap(target: FloatArray) { for (i in level.indices) { level[i] = target[i]; peak[i] = minOf(1f, target[i] + .06f) } }
}
