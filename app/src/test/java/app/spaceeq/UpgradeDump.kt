package app.spaceeq

import app.spaceeq.capture.CapturePlan
import app.spaceeq.core.*
import java.util.Locale

/** Everything an engine is told for one saved profile, as text, so two versions can be compared. */
object UpgradeDump {
    private fun f(a: FloatArray) = a.joinToString(",") { String.format(Locale.US, "%.3f", it) }

    fun system(e: EffectPlan) = "reverb=${e.reverb}\nvirt=${e.virt}\neq=${f(e.eqGains)}\npost=${f(e.postGains)}\ninput=${f(e.inputGainsDb)}\nloud=${e.loudnessMb}\nlimiter=${e.limiter} ${e.limiterCfg}\n" +
        "dp=${e.dpOn} ${e.eqStageOn} ${e.postStageOn}\nmbc=${e.mbc}"

    fun dump(p: Profile): String {
        val plan = EffectPlan.build(p, DeviceCaps.DEFAULT, DeviceClass.HEADPHONES, "Bluetooth", null, null)
        val c = CapturePlan.build(p, plan)
        return system(plan) + "\ncapture eq=${c.graphicEq}\ngain=${c.gainLeftDb} ${c.gainRightDb} post=${c.postGainDb} lim=${c.limiterThresholdDb} ${c.limiterReleaseMs} ${c.truePeak}\n" +
            "xfeed=${c.crossfeedMode} widen=${c.widen} ir=${c.convolverFile}\nsession=${c.session?.let(::system)}"
    }
}
