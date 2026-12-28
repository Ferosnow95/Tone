package app.spaceeq.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/*
 * Hearing match: a listening preference aid. It is NOT a medical test, not an audiogram and not a hearing aid.
 * Levels are relative to digital full scale and depend on the headphones and the volume setting.
 */

object Hearing {
    const val DISCLAIMER = "This is not a medical test. It only matches the sound to what you hear best on these headphones at this volume."
    /** The five frequencies of the engine's hearing match. */
    val FREQS = floatArrayOf(250f, 1000f, 2000f, 4000f, 8000f)
    const val MIN_DB = -72f
    /** Loudest tone ever generated, dB below full scale. */
    const val MAX_DB = -18f
    const val MAX_OFFSET_DB = 8f

    fun filters(r: HearingResult, strength: Float) = hearingFilters(r, strength)

    /** Boost per band for each ear relative to the best threshold of both, 0..8 dB; an untested band gets none. */
    fun offsets(left: List<Float?>, right: List<Float?>): Pair<List<Float>, List<Float>> {
        val ref = (left + right).filterNotNull().minOrNull() ?: MIN_DB
        fun f(l: List<Float?>) = List(FREQS.size) { i -> l.getOrNull(i)?.let { (it - ref).coerceIn(0f, MAX_OFFSET_DB) } ?: 0f }
        return f(left) to f(right)
    }
}

/** Width of the correction peaks, as the engine's own hearing match uses. */
private const val MATCH_Q = 1.1f

/** Peak filters per ear (left, right) as b0, b1, b2, a1, a2 lists. */
internal fun hearingFilters(r: HearingResult, strength: Float): Pair<List<DoubleArray>, List<DoubleArray>> {
    val s = strength.fin(0f).coerceIn(0f, 1f)
    fun ear(g: List<Float>) = Hearing.FREQS.indices.mapNotNull { i ->
        val db = (g.getOrElse(i) { 0f }.fin(0f).coerceIn(0f, Hearing.MAX_OFFSET_DB)) * s
        if (db < 0.05f) null else Biquad.coeffs(FilterType.PK, Hearing.FREQS[i], db, MATCH_Q)
    }
    val l = ear(r.left); val rr = ear(r.right)
    if (l.isEmpty() && rr.isEmpty()) return l to rr
    // neighbouring peaks add up, so the common cut is taken from the summed response: nothing ever gets louder
    var peak = 0f
    var f = 20f
    while (f < 20000f) {
        for (k in listOf(l, rr)) peak = maxOf(peak, k.fold(0f) { a, c -> a + Biquad.magDb(c, f) })
        f *= 1.03f
    }
    val gain = 10.0.pow(-peak / 20.0)
    val cut = doubleArrayOf(gain, 0.0, 0.0, 0.0, 0.0)
    return (listOf(cut) + l) to (listOf(cut) + rr)
}

/**
 * Ten tones (five per ear, left first) with a shortened Hughson-Westlake staircase: climb 6 dB until first heard,
 * then down 6 after "heard" and up 3 after "not heard". A level heard twice while climbing is the threshold.
 */
class HearingStaircase {
    var index = 0; private set
    val total = Hearing.FREQS.size * 2
    var levelDb = Hearing.MIN_DB; private set
    val done get() = index >= total
    val rightEar get() = index >= Hearing.FREQS.size
    val freq get() = Hearing.FREQS[index % Hearing.FREQS.size]

    private val thresholds = arrayOfNulls<Float>(total)
    private val heardAt = HashMap<Float, Int>()
    private var found = false
    private var climbing = true
    private var answers = 0

    fun answer(heard: Boolean) {
        if (done) return
        answers++
        if (heard) {
            if (climbing && found) {
                val n = (heardAt[levelDb] ?: 0) + 1
                heardAt[levelDb] = n
                if (n >= 2) return finish(levelDb)
            }
            if (levelDb <= Hearing.MIN_DB) return finish(levelDb)
            found = true; climbing = false
            levelDb = (levelDb - 6f).coerceAtLeast(Hearing.MIN_DB)
        } else {
            if (levelDb >= Hearing.MAX_DB) return finish(Hearing.MAX_DB)
            climbing = true
            levelDb = (levelDb + if (found) 3f else 6f).coerceAtMost(Hearing.MAX_DB)
        }
        if (answers >= MAX_ANSWERS) finish(heardAt.keys.minOrNull() ?: levelDb)
    }

    /** Leaves this tone untested. */
    fun skip() { if (!done) finish(null) }

    private fun finish(db: Float?) {
        thresholds[index] = db
        index++
        levelDb = Hearing.MIN_DB; heardAt.clear(); found = false; climbing = true; answers = 0
    }

    fun result(): HearingResult {
        val l = thresholds.copyOfRange(0, Hearing.FREQS.size).toList(); val r = thresholds.copyOfRange(Hearing.FREQS.size, total).toList()
        val (lo, ro) = Hearing.offsets(l, r)
        return HearingResult(lo, ro)
    }

    private companion object { const val MAX_ANSWERS = 30 }
}

/**
 * Pulsed pure tone in one ear (400 ms on, 300 ms off, 20 ms raised-cosine ramps), interleaved stereo float.
 * The amplitude is capped at [Hearing.MAX_DB] whatever is asked for, and level changes are smoothed.
 */
class HearingTone(private val rate: Int = 48000) {
    @Volatile var freq = 1000f
    @Volatile var levelDb = Hearing.MIN_DB
    @Volatile var rightEar = false

    private var phase = 0.0
    private var pos = 0
    private var amp = 0.0
    private val on = rate * 4 / 10
    private val cycle = rate * 7 / 10
    private val fade = rate / 50

    fun fill(out: FloatArray, frames: Int) {
        val max = 10.0.pow(Hearing.MAX_DB / 20.0)
        val target = 10.0.pow(levelDb.fin(Hearing.MIN_DB).coerceIn(Hearing.MIN_DB, Hearing.MAX_DB) / 20.0)
        val step = 2 * PI * freq / rate
        val right = rightEar
        for (i in 0 until frames) {
            val env = when {
                pos < fade -> 0.5 * (1 - cos(PI * pos / fade))
                pos < on - fade -> 1.0
                pos < on -> 0.5 * (1 - cos(PI * (on - pos) / fade))
                else -> 0.0
            }
            amp += (target - amp) * 0.002
            val s = (sin(phase) * (amp * env).coerceIn(0.0, max)).toFloat()
            out[2 * i] = if (right) 0f else s
            out[2 * i + 1] = if (right) s else 0f
            phase += step
            if (phase >= 2 * PI) phase -= 2 * PI
            if (++pos >= cycle) pos = 0
        }
    }
}

data class HearingResult(val left: List<Float>, val right: List<Float>, val deviceName: String = "")

/** Results per output device key. */
object HearingStore {
    fun toJson(m: Map<String, HearingResult>): String {
        val o = JSONObject()
        for ((k, r) in m) o.put(k, JSONObject().put("device", r.deviceName).put("l", JSONArray(r.left.map { it.toDouble() })).put("r", JSONArray(r.right.map { it.toDouble() })))
        return o.toString()
    }
    fun fromJson(s: String?): Map<String, HearingResult> = runCatching {
        val o = JSONObject(s!!); val out = LinkedHashMap<String, HearingResult>()
        fun list(a: JSONArray) = List(Hearing.FREQS.size) { a.optDouble(it, 0.0).toFloat().fin(0f).coerceIn(0f, Hearing.MAX_OFFSET_DB) }
        for (k in o.keys()) { val e = o.getJSONObject(k); out[k] = HearingResult(list(e.getJSONArray("l")), list(e.getJSONArray("r")), e.optString("device")) }
        out
    }.getOrDefault(emptyMap<String, HearingResult>())
}
