package app.spaceeq.core

import org.json.JSONObject
import kotlin.math.pow

/*
 * Weekly sound dose estimate, following RootlessJamesDSP/TarnDSP's EarSafetyManager (GPL-3.0) and the
 * WHO / ITU-T H.870 adult allowance: 80 dBA for 40 hours a week is 100 %, 3 dB exchange rate, nothing below
 * 60 dBA. The level comes from the digital signal and an assumed headphone loudness, so it is an estimate.
 */
object DoseMath {
    const val WEEK_REF_SECONDS = 40.0 * 3600.0
    const val MIN_DOSE_DBA = 60f
    /** Levels below this do not count as listening time. */
    const val ACTIVE_DBA = 30f

    /** Share of the weekly allowance (1.0 = all of it) used by [seconds] at [dba]. */
    fun fraction(seconds: Double, dba: Float): Double =
        if (!dba.isFinite() || dba < MIN_DOSE_DBA || seconds <= 0) 0.0 else seconds / WEEK_REF_SECONDS * 10.0.pow((dba - 80.0) / 10.0)
}

data class DoseSnapshot(val todayPercent: Float, val weekPercent: Float, val todayMinutes: Int, val estimatedDba: Float = 0f, val reductionDb: Float = 0f)

/** Rolling seven days, one entry per epoch day. */
class DoseLog(private val dose: HashMap<Long, Double> = HashMap(), private val seconds: HashMap<Long, Double> = HashMap()) {
    fun add(day: Long, dt: Double, dba: Float) {
        prune(day)
        // long gaps mean the clock jumped or nothing was measured
        if (dt <= 0 || dt > 10 || !dba.isFinite() || dba < DoseMath.ACTIVE_DBA) return
        seconds[day] = (seconds[day] ?: 0.0) + dt
        val f = DoseMath.fraction(dt, dba)
        if (f > 0) dose[day] = (dose[day] ?: 0.0) + f
    }
    private fun prune(today: Long) { dose.keys.removeAll { it < today - 6 || it > today }; seconds.keys.removeAll { it < today - 6 || it > today } }

    fun snapshot(day: Long, dba: Float = 0f, reduction: Float = 0f): DoseSnapshot {
        prune(day)
        return DoseSnapshot(((dose[day] ?: 0.0) * 100).toFloat(), (dose.values.sum() * 100).toFloat(), ((seconds[day] ?: 0.0) / 60).toInt(), dba, reduction)
    }

    fun toJson(): String = JSONObject().also { o ->
        for (day in seconds.keys + dose.keys) o.put(day.toString(), JSONObject().put("d", dose[day] ?: 0.0).put("s", seconds[day] ?: 0.0))
    }.toString()

    companion object {
        fun fromJson(s: String?): DoseLog = runCatching {
            val o = JSONObject(s!!); val d = HashMap<Long, Double>(); val sec = HashMap<Long, Double>()
            for (k in o.keys()) { val e = o.getJSONObject(k); d[k.toLong()] = e.optDouble("d", 0.0); sec[k.toLong()] = e.optDouble("s", 0.0) }
            DoseLog(d, sec)
        }.getOrDefault(DoseLog())
    }
}
