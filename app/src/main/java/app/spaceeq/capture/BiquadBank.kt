package app.spaceeq.capture

/**
 * A cascade of biquads over interleaved stereo float, with its own list per channel. Built on the control thread,
 * run on the audio thread; [process] does not allocate. Coefficients are b0, b1, b2, a1, a2.
 */
class BiquadBank(left: List<DoubleArray>, right: List<DoubleArray>) {
    private class Channel(k: List<DoubleArray>) {
        val n = k.size
        val c = DoubleArray(n * 5).also { a -> k.forEachIndexed { i, s -> s.copyInto(a, i * 5) } }
        /** x1, x2, y1, y2 per section. */
        val z = DoubleArray(n * 4)

        fun process(buf: FloatArray, frames: Int, offset: Int) {
            for (s in 0 until n) {
                val b0 = c[s * 5]; val b1 = c[s * 5 + 1]; val b2 = c[s * 5 + 2]; val a1 = c[s * 5 + 3]; val a2 = c[s * 5 + 4]
                var x1 = z[s * 4]; var x2 = z[s * 4 + 1]; var y1 = z[s * 4 + 2]; var y2 = z[s * 4 + 3]
                var i = offset
                for (f in 0 until frames) {
                    val x = buf[i].toDouble()
                    var y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                    // also clears denormals and anything not finite
                    if (!(y > 1e-25 || y < -1e-25) || y > 1e6 || y < -1e6) y = 0.0
                    x2 = x1; x1 = if (x > -1e6 && x < 1e6) x else 0.0; y2 = y1; y1 = y
                    buf[i] = y.toFloat()
                    i += 2
                }
                z[s * 4] = x1; z[s * 4 + 1] = x2; z[s * 4 + 2] = y1; z[s * 4 + 3] = y2
            }
        }
    }

    private val l = Channel(left)
    private val r = Channel(right)
    val empty get() = l.n == 0 && r.n == 0

    /** Takes over the signal history of [old] so a changed setting continues smoothly. Only before the first [process]. */
    fun carry(old: BiquadBank) {
        if (old.l.n == l.n) old.l.z.copyInto(l.z)
        if (old.r.n == r.n) old.r.z.copyInto(r.z)
    }

    fun process(buf: FloatArray, frames: Int) {
        l.process(buf, frames, 0)
        r.process(buf, frames, 1)
    }
}
