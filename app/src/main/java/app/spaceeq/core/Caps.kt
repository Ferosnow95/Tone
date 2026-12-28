package app.spaceeq.core

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer
import org.json.JSONArray
import org.json.JSONObject

enum class PreDelayMode { REVERB_DELAY, REFLECTIONS_DELAY, NONE }

data class ParamCap(val supported: Boolean, val min: Int, val max: Int)

data class ReverbDef(val idx: Int, val name: String, val size: Int, val docMin: Int, val docMax: Int, val nominal: Int)

/** What this device's effects accept; probed once and cached per build fingerprint. */
data class DeviceCaps(
    val fingerprint: String, val probed: Boolean, val reverb: Map<Int, ParamCap>,
    val virtMin: Int, val virtMax: Int, val loudMinMb: Int, val loudMaxMb: Int, val dpMinDb: Float, val dpMaxDb: Float,
    val notes: List<String> = emptyList(),
) {
    private fun cap(i: Int) = reverb[i] ?: DOC.getValue(i)
    fun supported(i: Int) = usable(i)
    private fun usable(i: Int) = cap(i).let { it.supported && it.max > it.min }
    fun min(i: Int) = cap(i).min
    fun max(i: Int) = cap(i).max
    val decayMax get() = cap(2).max.coerceAtLeast(ReverbMath.MIN_DECAY_MS + 1)
    val preDelayMode get() = when {
        usable(7) && cap(7).max >= 20 -> PreDelayMode.REVERB_DELAY
        usable(5) && cap(5).max >= 20 -> PreDelayMode.REFLECTIONS_DELAY
        else -> PreDelayMode.NONE
    }
    fun clamp(i: Int, v: Int): Int = cap(i).let { v.coerceIn(it.min, maxOf(it.min, it.max)) }

    fun toJson(): JSONObject {
        val arr = JSONArray()
        for (d in DEFS) arr.put(JSONObject().put("index", d.idx).put("name", d.name).put("supported", cap(d.idx).supported).put("min", cap(d.idx).min).put("max", cap(d.idx).max).put("documentedMin", d.docMin).put("documentedMax", d.docMax))
        return JSONObject().put("fingerprint", fingerprint).put("probed", probed).put("reverbParams", arr).put("preDelayMode", preDelayMode.name)
            .put("virtualizerStrength", JSONObject().put("min", virtMin).put("max", virtMax))
            .put("loudnessGainMb", JSONObject().put("min", loudMinMb).put("max", loudMaxMb))
            .put("dynamicsProcessingBandGainDb", JSONObject().put("min", dpMinDb).put("max", dpMaxDb)).put("notes", JSONArray(notes)).put("refusedVirtualizerModes", JSONArray(VirtSupport.refusedSet.value.toList()))
    }

    companion object {
        val DEFS = listOf(
            ReverbDef(0, "roomLevel", 2, -9000, 0, -600), ReverbDef(1, "roomHF", 2, -9000, 0, -200), ReverbDef(2, "decayTime", 4, 100, 20000, 1000),
            ReverbDef(3, "decayHFRatio", 2, 100, 2000, 1000), ReverbDef(4, "reflectionsLevel", 2, -9000, 1000, -1000),
            ReverbDef(5, "reflectionsDelay", 4, 0, 300, 20), ReverbDef(6, "reverbLevel", 2, -9000, 2000, -1000),
            ReverbDef(7, "reverbDelay", 4, 0, 100, 20), ReverbDef(8, "diffusion", 2, 0, 1000, 500), ReverbDef(9, "density", 2, 0, 1000, 500),
        )
        private val DOC = DEFS.associate { it.idx to ParamCap(true, it.docMin, if (it.idx == 2) 7000 else it.docMax) }
        /** Documented ranges, with the known NXP decay ceiling; used until the device has been probed. */
        /**
         * Built-in values measured on the target phone (NXP reverb): room -6000..0, roomHF -4000..0, decay 100..7000,
         * no reflections level, reflections delay 0..1 (unusable), reverb level -6000..0, reverb delay 0..65 ms.
         */
        val DEFAULT = DeviceCaps("builtin", false, DOC + mapOf(
            0 to ParamCap(true, -6000, 0), 1 to ParamCap(true, -4000, 0), 2 to ParamCap(true, 100, 7000),
            4 to ParamCap(false, 0, 0), 5 to ParamCap(false, 0, 1), 6 to ParamCap(true, -6000, 0), 7 to ParamCap(true, 0, 65),
        ), 0, 1000, -3000, 3000, -60f, 30f)
        @Volatile var active: DeviceCaps? = null
        fun current(): DeviceCaps = active ?: DEFAULT

        fun fromJson(o: JSONObject): DeviceCaps? = runCatching {
            val m = HashMap<Int, ParamCap>()
            val a = o.getJSONArray("reverbParams")
            for (i in 0 until a.length()) a.getJSONObject(i).let { m[it.getInt("index")] = ParamCap(it.getBoolean("supported"), it.getInt("min"), it.getInt("max")) }
            DeviceCaps(o.getString("fingerprint"), o.getBoolean("probed"), m,
                o.getJSONObject("virtualizerStrength").getInt("min"), o.getJSONObject("virtualizerStrength").getInt("max"),
                o.getJSONObject("loudnessGainMb").getInt("min"), o.getJSONObject("loudnessGainMb").getInt("max"),
                o.getJSONObject("dynamicsProcessingBandGainDb").getDouble("min").toFloat(), o.getJSONObject("dynamicsProcessingBandGainDb").getDouble("max").toFloat())
        }.getOrNull()
    }
}

/** Finds the accepted interval of a parameter by trying values and bisecting; the predicate says whether a value was taken. */
object CapSearch {
    fun seed(candidates: List<Int>, accepts: (Int) -> Boolean): Int? = candidates.distinct().firstOrNull(accepts)

    fun range(seed: Int, domMin: Int, domMax: Int, accepts: (Int) -> Boolean): IntRange {
        var lo: Int
        if (accepts(domMin)) lo = domMin else {
            var bad = domMin; var good = seed
            while (good - bad > 1) { val mid = bad + (good - bad) / 2; if (accepts(mid)) good = mid else bad = mid }
            lo = good
        }
        var hi: Int
        if (accepts(domMax)) hi = domMax else {
            var good = seed; var bad = domMax
            while (bad - good > 1) { val mid = good + (bad - good) / 2; if (accepts(mid)) good = mid else bad = mid }
            hi = good
        }
        return lo..hi
    }
}

object DeviceCapsProbe {
    /** Probes every EnvironmentalReverb parameter plus the virtualizer, loudness and DynamicsProcessing limits on a fresh chain. */
    fun run(chain: SessionChain): DeviceCaps {
        val notes = ArrayList<String>()
        val rev = HashMap<Int, ParamCap>()
        val rfx = chain.reverb.fx.takeUnless { chain.presetReverb }
        for (d in DeviceCaps.DEFS) {
            if (rfx == null) { rev[d.idx] = ParamCap(false, 0, 0); continue }
            val accepts = { v: Int ->
                val blob = if (d.size == 2) EffectIo.i16(v) else EffectIo.i32(v)
                EffectIo.setParam(rfx, EffectIo.i32(d.idx), blob) == 0 && EffectIo.readInt(rfx, d.idx, d.size).let { it == null || it == v }
            }
            val seed = CapSearch.seed(listOf(d.nominal, d.docMin, d.docMax, (d.docMin + d.docMax) / 2, d.docMin / 2, d.docMax / 2), accepts)
            if (seed == null) { rev[d.idx] = ParamCap(false, 0, 0); notes += "reverb ${d.name}: no value accepted" }
            else {
                val r = CapSearch.range(seed, d.docMin, d.docMax, accepts)
                rev[d.idx] = if (r.last - r.first < 2) ParamCap(false, r.first, r.last) else ParamCap(true, r.first, r.last)
                if (r.last - r.first < 2) notes += "reverb ${d.name}: only ${r.first}..${r.last} accepted, treated as unsupported"
                if (r.first != d.docMin || r.last != d.docMax) notes += "reverb ${d.name}: accepts ${r.first}..${r.last} (documented ${d.docMin}..${d.docMax})"
            }
        }
        var vMin = 0; var vMax = 1000
        (chain.virt.fx as? Virtualizer)?.let { fx ->
            val acc = { v: Int -> try { fx.setStrength(v.toShort()); true } catch (t: Throwable) { false } }
            CapSearch.seed(listOf(500, 0, 1000), acc)?.let { s -> CapSearch.range(s, 0, 1000, acc).let { vMin = it.first; vMax = it.last } }
            if (vMin != 0 || vMax != 1000) notes += "virtualizer strength accepts $vMin..$vMax"
        }
        var lMin = -3000; var lMax = 3000
        chain.loud.fx?.let { fx ->
            val acc = { v: Int -> EffectIo.setParam(fx, EffectIo.i32(0), EffectIo.i32(v)) == 0 && EffectIo.readInt(fx, 0, 4).let { it == null || it == v } }
            CapSearch.seed(listOf(0, 600, -600), acc)?.let { s -> CapSearch.range(s, -3000, 3000, acc).let { lMin = it.first; lMax = it.last }; acc(0) }
            notes += "loudness gain accepts $lMin..$lMax mB"
        }
        var gMin = -60f; var gMax = 30f
        (chain.dp.fx as? DynamicsProcessing)?.let { fx ->
            val acc = { v: Int ->
                try {
                    val eq = fx.getPreEqByChannelIndex(0); eq.getBand(0).gain = v.toFloat(); fx.setPreEqByChannelIndex(0, eq)
                    kotlin.math.abs(fx.getPreEqByChannelIndex(0).getBand(0).gain - v) < 0.6f
                } catch (t: Throwable) { false }
            }
            CapSearch.seed(listOf(0, 6, -6), acc)?.let { s -> CapSearch.range(s, -60, 30, acc).let { gMin = it.first.toFloat(); gMax = it.last.toFloat() }; acc(0) }
            notes += "DynamicsProcessing band gain accepts $gMin..$gMax dB"
        }
        return DeviceCaps(android.os.Build.FINGERPRINT, true, rev, vMin, vMax, lMin, lMax, gMin, gMax, notes)
    }
}

/** Virtualizer modes the device refused on a given output; cached so a refusal is never retried in a loop. */
object VirtSupport {
    val refusedSet = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    @Volatile var persist: (String) -> Unit = {}
    fun key(mode: String, route: String) = "$mode@$route"
    fun refused(mode: String, route: String) = key(mode, route) in refusedSet.value
    /** Returns true when this is a new refusal. */
    fun refuse(mode: String, route: String): Boolean {
        val k = key(mode, route)
        if (k in refusedSet.value) return false
        refusedSet.value = refusedSet.value + k; persist(refusedSet.value.joinToString(",")); return true
    }
    fun load(s: String?) { refusedSet.value = s?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: emptySet() }
    fun clear() { refusedSet.value = emptySet(); persist("") }
}
