package app.spaceeq.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger

/** One parameter write on one effect, with the value read back straight afterwards. */
data class WriteRecord(
    val ts: Long, val change: Int, val session: Int, val pkg: String, val effect: String, val param: String,
    val written: String, val rc: String, val readback: String, val mismatch: Boolean,
) {
    fun toJson() = JSONObject().put("ts", ts).put("change", change).put("session", session).put("pkg", pkg).put("effect", effect)
        .put("param", param).put("written", written).put("rc", rc).put("readback", readback).put("mismatch", mismatch)
    fun line() = "#$change s$session $effect.$param = $written rc=$rc readback=$readback${if (mismatch) "  MISMATCH" else ""}"
}

data class SelfCheckResult(
    val effect: String, val baselineDb: Double?, val effectDb: Double?, val baselineHz: Double?, val effectHz: Double?,
    val samples: Int, val note: String,
) {
    val deltaDb get() = if (baselineDb != null && effectDb != null) effectDb - baselineDb else null
    val deltaHz get() = if (baselineHz != null && effectHz != null) effectHz - baselineHz else null
    fun toJson() = JSONObject().put("effect", effect).put("baselineRmsDb", baselineDb ?: JSONObject.NULL).put("effectRmsDb", effectDb ?: JSONObject.NULL)
        .put("deltaRmsDb", deltaDb ?: JSONObject.NULL).put("baselineCentroidHz", baselineHz ?: JSONObject.NULL).put("effectCentroidHz", effectHz ?: JSONObject.NULL)
        .put("deltaCentroidHz", deltaHz ?: JSONObject.NULL).put("samples", samples).put("note", note)
}

object Diag {
    val verbose = MutableStateFlow(false)
    val selfCheckStatus = MutableStateFlow("")
    val selfCheck = MutableStateFlow<List<SelfCheckResult>>(emptyList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val changeSeq = AtomicInteger(0)
    @Volatile var currentChange = 0
    private val writes = ArrayDeque<WriteRecord>()
    private val trace = ArrayDeque<String>()
    private const val WRITE_CAP = 6000
    private const val TRACE_CAP = 3000

    @Synchronized
    fun record(r: WriteRecord) {
        if (writes.size >= WRITE_CAP) writes.removeFirst()
        writes.addLast(r)
        if (verbose.value) trace("write   ${r.line()}")
    }

    @Synchronized fun trace(line: String) {
        if (trace.size >= TRACE_CAP) trace.removeFirst()
        trace.addLast("${java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())}  $line")
    }

    @Synchronized fun writeRecords(): List<WriteRecord> = writes.toList()
    @Synchronized fun traceLines(): List<String> = trace.toList()

    /** Float/int readback agrees with what was written. */
    fun same(a: Double, b: Double, tol: Double = 0.06) = kotlin.math.abs(a - b) <= tol

    /** Called for every profile change when verbose logging is on: UI value, mapped value, then a before/after level snapshot. */
    fun onChange(old: Profile, new: Profile, cls: DeviceClass) {
        val id = changeSeq.incrementAndGet(); currentChange = id
        val diff = ChangeDiff.describe(old, new, cls)
        if (diff.isEmpty()) return
        val t = System.currentTimeMillis()
        val before = Viz.snapshotAt(t - 500)
        ReassertLog.add("change", null, null, "#$id ${diff.take(3).joinToString("; ")}${if (diff.size > 3) "; …" else ""}")
        trace("change  #$id\n    " + diff.joinToString("\n    "))
        scope.launch {
            delay(1000)
            val after = Viz.snapshotAt(System.currentTimeMillis())
            val msg = "#$id level before(-500ms) ${fmt(before)} -> after(+1s) ${fmt(after)}"
            trace("visual  $msg")
            ReassertLog.add("visual", null, null, msg)
        }
    }

    private fun fmt(s: VizSnap?) = if (s == null) "no signal" else "rms %.1f dB, centroid %.0f Hz".format(s.rmsDb, s.centroid)
}

/** Maps profile settings to what the effects actually receive; used by the diagnostics export and the change log. */
object DiagJson {
    fun mapped(p: Profile): JSONObject {
        val plan = EffectPlan.build(p)
        val bands = JSONArray()
        for (i in 0 until 10) bands.put(JSONObject().put("hz", EqMath.FREQS[i]).put("upperEdgeHz", plan.eqEdges[i]).put("userDb", p.tone.gains[i])
            .put("bassShelfDb", EqMath.shelfDb(EqMath.FREQS[i], EqMath.bassDb(p.tone.bass))).put("appliedDb", plan.eqGains[i]))
        val o = JSONObject()
        o.put("reverb", plan.reverb?.let { r ->
            JSONObject().put("roomMb", r.roomMb).put("roomHfMb", r.roomHfMb).put("decayMs", r.decayMs).put("decayHfRatioPermille", r.decayHfRatio)
                .put("reflectionsMb", r.reflectionsMb).put("reflectionsDelayMs", r.reflectionsDelayMs).put("reverbLevelMb", r.reverbMb)
                .put("reverbDelayMs", r.reverbDelayMs).put("diffusionPermille", r.diffusion).put("densityPermille", r.density)
        } ?: "off")
        o.put("virtualizer", plan.virt?.let { JSONObject().put("mode", if (it.binaural) "BINAURAL" else "TRANSAURAL").put("strength", it.strength) } ?: "off")
        o.put("eqBands", bands).put("preampDb", plan.preampDb)
        o.put("limiter", JSONObject().put("enabled", plan.limiter).put("attackMs", Limiter.ATTACK).put("releaseMs", Limiter.RELEASE)
            .put("ratio", Limiter.RATIO).put("thresholdDb", Limiter.THRESHOLD).put("postGainDb", Limiter.POST_GAIN))
        o.put("loudnessMb", plan.loudnessMb ?: "off")
        return o
    }

    fun ui(p: Profile): JSONObject = ProfileJson.toJson(p).also {
        val c = p.space.controls
        it.put("sliderPercent", JSONObject().put("amount", p.space.amount).put("size", (c.size * 100).toInt()).put("decay", (c.decay * 100).toInt())
            .put("wet", (c.wet * 100).toInt()).put("preDelay", (c.preDelay * 100).toInt()).put("damping", (c.damping * 100).toInt())
            .put("density", (c.density * 100).toInt()).put("virtStrength", (p.space.virtStrength * 100).toInt())
            .put("depth", p.tone.depth).put("bass", p.tone.bass).put("loudness", p.tone.loudness))
    }

    fun settings(profiles: Map<DeviceClass, Profile>, active: DeviceClass): JSONObject {
        val o = JSONObject().put("activeProfile", active.name)
        for ((c, p) in profiles) o.put(c.name, JSONObject().put("ui", ui(p)).put("mapped", mapped(p)))
        return o
    }
}

object Limiter { const val ATTACK = 3f; const val RELEASE = 80f; const val RATIO = 12f; const val THRESHOLD = -2f; const val POST_GAIN = 0f }

/** Human readable "UI value -> mapped value" lines between two profiles. */
object ChangeDiff {
    private fun flatten(prefix: String, v: Any?, out: MutableMap<String, String>) {
        when (v) {
            is JSONObject -> v.keys().forEach { k -> flatten(if (prefix.isEmpty()) k else "$prefix.$k", v.get(k), out) }
            is JSONArray -> for (i in 0 until v.length()) flatten("$prefix[$i]", v.get(i), out)
            else -> out[prefix] = v.toString()
        }
    }

    fun describe(old: Profile, new: Profile, cls: DeviceClass): List<String> {
        val lines = ArrayList<String>()
        fun diff(tag: String, a: JSONObject, b: JSONObject) {
            val fa = HashMap<String, String>(); val fb = LinkedHashMap<String, String>()
            flatten("", a, fa); flatten("", b, fb)
            for ((k, v) in fb) if (fa[k] != v) lines += "$tag $k: ${fa[k]} -> $v"
        }
        diff("ui", ProfileJson.toJson(old).also { it.remove("sliderPercent") }, ProfileJson.toJson(new))
        diff("mapped", DiagJson.mapped(old), DiagJson.mapped(new))
        return lines.map { "[${cls.name.lowercase()}] $it" }
    }
}
