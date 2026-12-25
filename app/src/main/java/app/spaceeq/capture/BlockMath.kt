package app.spaceeq.capture

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** Allocation-free helpers for interleaved stereo float blocks. */
object BlockMath {
    fun linear(db: Float): Float = 10f.pow(db / 20f)
    fun db(lin: Float): Float = if (lin > 1e-6f) 20f * log10(lin) else -120f

    /** Largest absolute sample per channel, over every frame: out[0] left, out[1] right. */
    fun peaks(buf: FloatArray, frames: Int, out: FloatArray) {
        var l = 0f; var r = 0f
        for (f in 0 until frames) {
            val a = abs(buf[2 * f]); val b = abs(buf[2 * f + 1])
            if (a > l) l = a
            if (b > r) r = b
        }
        out[0] = l; out[1] = r
    }

    fun meanSquare(buf: FloatArray, frames: Int): Float {
        var sum = 0f
        for (i in 0 until frames * 2) sum += buf[i] * buf[i]
        return sum / (frames * 2)
    }

    /** Copies [src] into [dst] with per-channel gain ramped from the old value to the new one, so changes do not click. */
    fun gain(src: FloatArray, dst: FloatArray, frames: Int, fromL: Float, fromR: Float, toL: Float, toR: Float) {
        for (f in 0 until frames) {
            val t = (f + 1f) / frames
            dst[2 * f] = src[2 * f] * (fromL + (toL - fromL) * t)
            dst[2 * f + 1] = src[2 * f + 1] * (fromR + (toR - fromR) * t)
        }
    }

    /**
     * Moves [buf] towards [other]: the share of [other] starts at [mix], moves to [target] by 1/[fadeFrames] per frame
     * and the value it reaches is returned.
     */
    fun crossfade(buf: FloatArray, other: FloatArray, frames: Int, mix: Float, target: Float, fadeFrames: Int): Float {
        var m = mix
        val step = 1f / fadeFrames
        for (f in 0 until frames) {
            m = if (m < target) minOf(target, m + step) else maxOf(target, m - step)
            buf[2 * f] += (other[2 * f] - buf[2 * f]) * m
            buf[2 * f + 1] += (other[2 * f + 1] - buf[2 * f + 1]) * m
        }
        return m
    }

    /**
     * Gain for the original in an A/B comparison: matches its short-term RMS to the processed signal,
     * but never lifts its peak above full scale.
     */
    fun compareGain(processedMeanSquare: Float, originalMeanSquare: Float, originalPeak: Float): Float {
        val match = if (originalMeanSquare > 1e-10f && processedMeanSquare > 1e-10f) sqrt(processedMeanSquare / originalMeanSquare) else 1f
        return if (originalPeak > 0f) minOf(match, 1f / originalPeak) else match
    }
}
