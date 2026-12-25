package app.spaceeq.capture

/** One reading of the capture meters. Index 0 is left, 1 is right; levels are dBFS. */
data class MeterSnapshot(
    val input: List<Float>, val beforeLimiter: List<Float>, val output: List<Float>,
    /** Before-limiter peak held for [MeterMath.HOLD_MS]. */
    val hold: List<Float>,
    val clip: List<Boolean>,
    val reductionDb: Float, val underruns: Int,
    /** Largest amount by which either channel went over full scale since the last reset, 0 when neither did. */
    val excessDb: Float,
)

/** Peak hold and clip lights. Fed with linear peaks; not thread safe. */
class MeterMath {
    private val hold = floatArrayOf(-120f, -120f)
    private val holdAt = LongArray(2)
    private val clipAt = longArrayOf(Long.MIN_VALUE / 2, Long.MIN_VALUE / 2)
    private var excess = 0f

    fun update(now: Long, input: FloatArray, pre: FloatArray, output: FloatArray, reductionDb: Float, underruns: Int): MeterSnapshot {
        val preDb = FloatArray(2) { BlockMath.db(pre[it]) }
        for (ch in 0..1) {
            if (preDb[ch] >= hold[ch] || now - holdAt[ch] > HOLD_MS) { hold[ch] = preDb[ch]; holdAt[ch] = now }
            if (pre[ch] >= 1f) { clipAt[ch] = now; excess = maxOf(excess, preDb[ch]) }
        }
        return MeterSnapshot(
            input.map { BlockMath.db(it) }, preDb.toList(), output.map { BlockMath.db(it) }, hold.toList(),
            List(2) { now - clipAt[it] <= HOLD_MS }, reductionDb, underruns, excess,
        )
    }

    fun reset() {
        hold.fill(-120f); holdAt.fill(0); clipAt.fill(Long.MIN_VALUE / 2); excess = 0f
    }

    companion object { const val HOLD_MS = 1500L }
}
