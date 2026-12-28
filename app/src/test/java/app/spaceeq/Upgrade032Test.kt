package app.spaceeq

import app.spaceeq.capture.CapturePlan
import app.spaceeq.capture.FxPlan
import app.spaceeq.core.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Profiles written by 0.3.1.1, with the plans that version made of them. */
class Upgrade032Test {
    private val cases = javaClass.classLoader!!.getResource("upgrade0311.txt")!!.readText().split("\n#####\n").filter { it.isNotBlank() }
        .map { it.substringBefore("\n=====\n") to it.substringAfter("\n=====\n") }

    @Test fun savedProfilesSoundTheSame() {
        assertEquals(3, cases.size)
        for ((json, plan) in cases) {
            val p = ProfileJson.fromJson(JSONObject(json))
            assertEquals(plan.trimEnd(), UpgradeDump.dump(p).trimEnd())
            assertEquals(EffectsConfig(), p.fx)
            val c = CapturePlan.build(p, EffectPlan.build(p, DeviceCaps.DEFAULT, DeviceClass.HEADPHONES, "Bluetooth", null, null))
            assertEquals(FxPlan(), c.fx)
        }
    }

    @Test fun nothingSavedIsLostOnRewrite() {
        for ((json, _) in cases) {
            val old = JSONObject(json)
            val new = JSONObject(ProfileJson.toJson(ProfileJson.fromJson(old)).toString())
            // numbers compare by value (0 and 0.0 are the same), and new keys are allowed
            fun plain(v: Any?): Any? = when (v) {
                is JSONObject -> v.keys().asSequence().associateWith { plain(v.get(it)) }
                is org.json.JSONArray -> List(v.length()) { plain(v.get(it)) }
                is Number -> v.toDouble().toFloat()
                else -> v
            }
            fun has(want: Any?, got: Any?): Boolean = if (want is Map<*, *>) got is Map<*, *> && want.all { has(it.value, got[it.key]) } else want == got
            for (k in old.keys()) assertTrue("$k ${old.get(k)} ${new.get(k)}", has(plain(old.get(k)), plain(new.get(k))))
        }
    }
}
