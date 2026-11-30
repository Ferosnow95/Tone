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
        val bad = r.rc != "0" && r.rc != "true" && r.param != "enabled" || r.rc.startsWith("exception") || r.rc == "false"
        if (bad) reject(r)
    }

    private var lastReject = ""; private var lastRejectAt = 0L
    /** A refused write is always shown as its own line, whatever the verbose setting. */
    private fun reject(r: WriteRecord) {
        val msg = "${r.effect}.${r.param} = ${r.written} -> code ${r.rc}"
        val now = System.currentTimeMillis()
        if (msg == lastReject && now - lastRejectAt < 2000) return
        lastReject = msg; lastRejectAt = now
        ReassertLog.add("rejected", r.session, r.pkg, msg)
    }

    @Synchronized fun trace(line: String) {
        if (trace.size >= TRACE_CAP) trace.removeFirst()
        trace.addLast("${java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())}  $line")
    }

    @Synchronized fun writeRecords(): List<WriteRecord> = writes.toList()
    @Synchronized fun traceLines(): List<String> = trace.toList()

    /** Float/int readback agrees with what was written. */
    fun same(a: Double, b: Double, tol: Double = 0.06) = kotlin.math.abs(a - b) <= tol

    private var gOpen = false
    private var gStart: Profile = Profile()
    private var gLast: Profile = Profile()
    private var gCls = DeviceClass.HEADPHONES
    private var gId = 0
    private var gBefore: VizSnap? = null
    private var gTimer: kotlinx.coroutines.Job? = null

    /** Called for each profile change while verbose logging is on. A gesture is a run of changes ended by release or 400 ms of quiet. */
    @Synchronized
    fun onChange(old: Profile, new: Profile, cls: DeviceClass) {
        if (!gOpen) {
            gOpen = true; gStart = old; gCls = cls; gId = changeSeq.incrementAndGet(); currentChange = gId
            gBefore = Viz.snapshotAt(System.currentTimeMillis() - 500)
        }
        gLast = new
        gTimer?.cancel()
        gTimer = scope.launch { delay(400); endGesture() }
    }

    /** Slider released (or quiet): one line for the whole gesture and one level snapshot 1.5 s later. */
    @Synchronized
    fun endGesture() {
        if (!gOpen) return
        gOpen = false; gTimer?.cancel()
        val id = gId; val before = gBefore
        val diff = ChangeDiff.describe(gStart, gLast, gCls)
        if (diff.isEmpty()) return
        ReassertLog.add("change", null, null, "#$id ${diff.take(3).joinToString("; ")}${if (diff.size > 3) "; …" else ""}")
        trace("change  #$id\n    " + diff.joinToString("\n    "))
        scope.launch {
            delay(1500)
            val after = Viz.snapshotAt(System.currentTimeMillis())
            val msg = "#$id level before(-500ms) ${fmt(before)} -> after(+1.5s) ${fmt(after)}"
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
        val bd = plan.breakdown
        for (i in 0 until Grid.N) bands.put(JSONObject().put("hz", Grid.CENTERS[i]).put("upperEdgeHz", plan.eqEdges[i])
            .put("userDb", bd?.user?.get(i) ?: 0f).put("bassShelfDb", bd?.bass?.get(i) ?: 0f).put("autoEqDb", bd?.autoEq?.get(i) ?: 0f)
            .put("targetDb", bd?.target?.get(i) ?: 0f).put("tiltDb", bd?.tilt?.get(i) ?: 0f).put("ddcDb", bd?.ddc?.get(i) ?: 0f).put("appliedDb", plan.eqGains[i]).put("postDb", plan.postGains[i]))
        val o = JSONObject()
        o.put("reverb", plan.reverb?.let { r ->
            JSONObject().put("roomMb", r.roomMb).put("roomHfMb", r.roomHfMb).put("decayMs", r.decayMs).put("decayHfRatioPermille", r.decayHfRatio)
                .put("reflectionsMb", r.reflectionsMb).put("reflectionsDelayMs", r.reflectionsDelayMs).put("reverbLevelMb", r.reverbMb)
                .put("reverbDelayMs", r.reverbDelayMs).put("diffusionPermille", r.diffusion).put("densityPermille", r.density)
        } ?: "off")
        o.put("virtualizer", plan.virt?.let { JSONObject().put("mode", if (it.binaural) "BINAURAL" else "TRANSAURAL").put("strength", it.strength) } ?: "off")
        o.put("eqBands", bands).put("preampDb", plan.preampDb).put("inputGainsDb", JSONArray(plan.inputGainsDb.map { it.toDouble() }))
        o.put("limiter", JSONObject().put("enabled", plan.limiter).put("attackMs", plan.limiterCfg.attackMs).put("releaseMs", plan.limiterCfg.releaseMs)
            .put("ratio", plan.limiterCfg.ratio).put("thresholdDb", plan.limiterCfg.thresholdDb).put("postGainDb", plan.limiterCfg.postGainDb))
        o.put("mbc", if (!plan.mbc.on) "off" else JSONArray(plan.mbc.bands.map { m -> JSONObject().put("enabled", m.enabled).put("upperHz", m.cutoffHz).put("ratio", m.ratio).put("thresholdDb", m.thresholdDb)
            .put("preGainDb", m.preGainDb).put("postGainDb", m.postGainDb).put("attackMs", m.attackMs).put("releaseMs", m.releaseMs) }))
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
