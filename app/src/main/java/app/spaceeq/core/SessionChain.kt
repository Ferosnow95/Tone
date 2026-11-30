package app.spaceeq.core

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer

/** The effects Space EQ holds on one audio session. */
const val SELF_MS = 1500L

class SessionChain(val session: Int, var pkg: String, private val myPid: Int) {
    class Slot(val name: String, var fx: AudioEffect? = null, var error: String? = null, var attempts: Int = 0)

    val reverb = Slot("Reverb"); val virt = Slot("Virtualizer"); val dp = Slot("Equalizer"); val loud = Slot("Loudness")
    val slots get() = listOf(dp, reverb, virt, loud)

    /** Set when a CLOSE broadcast or a missing track starts the 15 s keep-alive; 0 while open. */
    @Volatile var closedAt = 0L
    @Volatile var fingerprint: Fingerprint? = null
    @Volatile var holdOffUntil = 0L
    @Volatile var contested = false
    val lossTimes = ArrayDeque<Long>()
    /** When we last wrote to each slot (dp, reverb, virt, loud); the watchdog and listeners ignore our own changes for a while. */
    val touchedAt = LongArray(4)
    @Volatile var lastAssertAt = 0L
    @Volatile var retryStep = 0
    /** Consecutive watchdog misses of "not enabled" per slot, and the last enable return code we got. */
    val misses = IntArray(4)
    val lastEnableRc = IntArray(4) { -1 }
    val dumpLogged = HashSet<Int>()
    val lastDumpIds = Array(4) { emptyList<Int>() }
    val lastDumpMatch = arrayOfNulls<Int>(4)
    fun recentlyTouched(i: Int, ms: Long = SELF_MS) = System.currentTimeMillis() - touchedAt.getOrElse(i) { 0L } < ms
    private fun touchAll() { val n = System.currentTimeMillis(); for (i in touchedAt.indices) touchedAt[i] = n }
    var wanted = BooleanArray(4)
    /** Last successfully written value per parameter; unchanged values are not written again unless forced. */
    private val last = HashMap<String, String>()
    fun forgetAll() = last.clear()
    private fun forget(slot: String) { last.keys.removeAll { it.startsWith("$slot.") } }
    private fun changed(key: String, v: String, force: Boolean) = force || last[key] != v

    /** Called from effect callbacks: (chain, reason). */
    var onTrouble: (SessionChain, String) -> Unit = { _, _ -> }

    private fun create(slot: Slot, make: () -> AudioEffect) {
        if (slot.fx != null) return
        try {
            val fx = EffectRegistry.track(make(), session, "chain ${slot.name}")
            try {
            fx.setControlStatusListener { _, granted -> if (!granted) onTrouble(this, "control lost (${slot.name})") }
            fx.setEnableStatusListener { _, enabled ->
                val i = slots.indexOf(slot)
                val w = wanted.getOrElse(i) { false }
                if (!enabled && w && !recentlyTouched(i)) onTrouble(this, "enable lost (${slot.name})")
            }
            slot.fx = fx; slot.error = null; slot.attempts = 0
            } catch (t: Throwable) { EffectRegistry.release(fx); throw t }
        } catch (t: Throwable) {
            slot.attempts++
            slot.error = "${t.javaClass.simpleName}: ${t.cause?.message ?: t.message}"
        }
    }

    /** True when the framework reports the effect as released or unusable. */
    private fun dead(fx: AudioEffect): Boolean = try { fx.id; false } catch (t: Throwable) { true }

    /** Creates anything missing and drops anything dead. Returns names that were (re)created. */
    fun ensure(): List<String> {
        val made = ArrayList<String>()
        for (s in slots) {
            val f = s.fx
            if (f != null && dead(f)) { EffectRegistry.release(f); s.fx = null; forget(s.name) }
        }
        fun mk(s: Slot, make: () -> AudioEffect) { if (s.fx == null) { create(s, make); if (s.fx != null) { made += s.name; forget(s.name) } } }
        mk(dp) { EffectIo.createDynamics(session) }
        mk(reverb) { EffectIo.createReverb(session) }
        mk(virt) { EffectIo.createVirtualizer(session) }
        mk(loud) { EffectIo.createLoudness(session) }
        return made
    }

    private fun rec(effect: String, param: String, written: String, rc: String, readback: String, mismatch: Boolean) {
        slots.indexOfFirst { it.name == effect }.takeIf { it >= 0 }?.let { touchedAt[it] = System.currentTimeMillis() }
        Diag.record(WriteRecord(System.currentTimeMillis(), Diag.currentChange, session, pkg, effect, param, written, rc, readback, mismatch))
    }

    private val nativeOrder = java.nio.ByteOrder.nativeOrder()
    private fun readInt(fx: AudioEffect, id: Int, size: Int): Int? = try {
        val k = java.nio.ByteBuffer.allocate(4).order(nativeOrder).putInt(id).array()
        val v = ByteArray(size)
        val n = EffectIo.getParam(fx, k, v)
        if (n < 0) null else java.nio.ByteBuffer.wrap(v).order(nativeOrder).let { if (size == 2) it.short.toInt() else it.int }
    } catch (t: Throwable) { null }

    /**
     * Pushes parameters and the enabled state. Off effects are disabled, never flattened. Unchanged values are
     * skipped unless [force] (used for repairs); every write is recorded with a readback.
     */
    fun push(plan: EffectPlan, bypass: Boolean = false, force: Boolean = false): List<String> {
        val notes = ArrayList<String>()
        touchAll(); lastAssertAt = System.currentTimeMillis()
        wanted = if (bypass) BooleanArray(4) else booleanArrayOf(plan.dpOn, plan.reverb != null, plan.virt != null, plan.loudnessMb != null)
        (dp.fx as? DynamicsProcessing)?.let { fx -> if (wanted[0]) pushDp(fx, plan, notes, force) }
        reverb.fx?.let { fx ->
            plan.reverb?.takeIf { wanted[1] }?.let { p ->
                val names = listOf("roomLevel", "roomHF", "decayTime", "decayHFRatio", "reflectionsLevel", "reflectionsDelay", "reverbLevel", "reverbDelay", "diffusion", "density")
                val values = listOf(p.roomMb, p.roomHfMb, p.decayMs, p.decayHfRatio, p.reflectionsMb, p.reflectionsDelayMs, p.reverbMb, p.reverbDelayMs, p.diffusion, p.density)
                val sizes = listOf(2, 2, 4, 2, 2, 4, 2, 4, 2, 2)
                for ((i, k, v) in ReverbWire.writes(p)) {
                    val key = "Reverb.${names[i]}"
                    if (!changed(key, values[i].toString(), force)) continue
                    val r = EffectIo.setParam(fx, k, v)
                    val rb = readInt(fx, i, sizes[i])
                    if (r != 0) notes += "reverb ${names[i]}=$r" else last[key] = values[i].toString()
                    rec("Reverb", names[i], values[i].toString(), r.toString(), rb?.toString() ?: "n/a", rb != null && rb != values[i])
                }
            }
        }
        (virt.fx as? Virtualizer)?.let { fx ->
            plan.virt?.takeIf { wanted[2] }?.let { p ->
                val sig = "${p.binaural}/${p.auto}/${p.strength}"
                if (changed("Virtualizer.all", sig, force)) runCatching {
                    @Suppress("DEPRECATION")
                    fun force(m: Int) = fx.forceVirtualizationMode(m)
                    val want = when { p.auto -> Virtualizer.VIRTUALIZATION_MODE_AUTO; p.binaural -> Virtualizer.VIRTUALIZATION_MODE_BINAURAL; else -> Virtualizer.VIRTUALIZATION_MODE_TRANSAURAL }
                    val name = when { p.auto -> "AUTO"; p.binaural -> "BINAURAL"; else -> "TRANSAURAL" }
                    var ok = force(want)
                    var mode = runCatching { fx.virtualizationMode }.getOrNull()
                    rec("Virtualizer", "forceMode", name, ok.toString(), "mode=$mode", ok && mode != null && mode != want)
                    if (!ok && !p.auto) {
                        // a refused mode is cached per output and never retried; the effect picks its own mode instead
                        val key = if (p.binaural) "BINAURAL" else "TRANSAURAL"
                        if (VirtSupport.refuse(key, p.routeKey)) ReassertLog.add("virtmode", session, pkg, "$key refused on ${p.routeKey.ifEmpty { "this output" }}; using automatic mode")
                        ok = force(Virtualizer.VIRTUALIZATION_MODE_AUTO)
                        mode = runCatching { fx.virtualizationMode }.getOrNull()
                        rec("Virtualizer", "forceMode", "AUTO (fallback)", ok.toString(), "mode=$mode", false)
                    }
                    fx.setStrength(p.strength.toShort())
                    val rb = runCatching { fx.roundedStrength.toInt() }.getOrNull()
                    rec("Virtualizer", "strength", p.strength.toString(), "0", rb?.toString() ?: "n/a", rb != null && kotlin.math.abs(rb - p.strength) > 2)
                    last["Virtualizer.all"] = sig
                }.onFailure { notes += "virtualizer: ${it.message}"; rec("Virtualizer", "set", "-", "exception", it.message ?: "", true) }
            }
        }
        loud.fx?.let { fx ->
            plan.loudnessMb?.takeIf { wanted[3] }?.let { mb ->
                if (changed("Loudness.gain", mb.toString(), force)) {
                    val (k, v) = ReverbWire.loudnessWrite(mb); val r = EffectIo.setParam(fx, k, v)
                    val rb = readInt(fx, 0, 4)
                    if (r != 0) notes += "loudness=$r" else last["Loudness.gain"] = mb.toString()
                    rec("Loudness", "targetGainMb", mb.toString(), r.toString(), rb?.toString() ?: "n/a", rb != null && rb != mb)
                }
            }
        }
        slots.forEachIndexed { i, s ->
            s.fx?.let { fx ->
                if (changed("${s.name}.enabled", wanted[i].toString(), force)) {
                    val r = runCatching { fx.setEnabled(wanted[i]) }.getOrDefault(-999)
                    lastEnableRc[i] = r
                    val en = runCatching { fx.enabled }.getOrNull()
                    if (r != AudioEffect.SUCCESS) notes += "${s.name} enable=$r" else last["${s.name}.enabled"] = wanted[i].toString()
                    rec(s.name, "enabled", wanted[i].toString(), r.toString(), "enabled=$en hasControl=${runCatching { fx.hasControl() }.getOrNull()}", en != null && en != wanted[i])
                }
            }
        }
        return notes
    }

    private fun pushDp(fx: DynamicsProcessing, plan: EffectPlan, notes: MutableList<String>, force: Boolean) {
        val sig = plan.eqGains.joinToString(",") + "|" + plan.eqEdges.joinToString(",") + "|${plan.preampDb}|${plan.limiter}|${plan.eqStageOn}"
        if (!changed("Equalizer.dp", sig, force)) return
        runCatching {
            fx.setInputGainAllChannelsTo(plan.preampDb)
            val rb = runCatching { fx.getInputGainByChannelIndex(0) }.getOrNull()
            rec("Equalizer", "inputGainDb", plan.preampDb.toString(), "0", rb?.toString() ?: "n/a", rb != null && !Diag.same(rb.toDouble(), plan.preampDb.toDouble()))
            for (ch in 0 until 2) {
                val eq = fx.getPreEqByChannelIndex(ch)
                eq.isEnabled = plan.eqStageOn
                for (b in 0 until 10) { val band = eq.getBand(b); band.isEnabled = true; band.cutoffFrequency = plan.eqEdges[b]; band.gain = plan.eqGains[b] }
                var rc = "0"
                try { fx.setPreEqByChannelIndex(ch, eq) } catch (t: Throwable) { rc = "exception ${t.message}"; notes += "EQ ch$ch: ${t.message}" }
                val back = runCatching { fx.getPreEqByChannelIndex(ch) }.getOrNull()
                for (b in 0 until 10) {
                    val bb = back?.getBand(b)
                    val bad = bb != null && (!Diag.same(bb.gain.toDouble(), plan.eqGains[b].toDouble()) || !Diag.same(bb.cutoffFrequency.toDouble(), plan.eqEdges[b].toDouble(), 1.0))
                    rec("Equalizer", "ch$ch.band$b", "${"%.0f".format(plan.eqEdges[b])} Hz edge, ${"%.2f".format(plan.eqGains[b])} dB", rc,
                        bb?.let { "${"%.0f".format(it.cutoffFrequency)} Hz edge, ${"%.2f".format(it.gain)} dB, enabled=${it.isEnabled}" } ?: "n/a", bad)
                }
                val lim = fx.getLimiterByChannelIndex(ch)
                lim.isEnabled = plan.limiter
                lim.attackTime = Limiter.ATTACK; lim.releaseTime = Limiter.RELEASE; lim.ratio = Limiter.RATIO; lim.threshold = Limiter.THRESHOLD; lim.postGain = Limiter.POST_GAIN
                var lrc = "0"
                try { fx.setLimiterByChannelIndex(ch, lim) } catch (t: Throwable) { lrc = "exception ${t.message}"; notes += "limiter ch$ch: ${t.message}" }
                val lb = runCatching { fx.getLimiterByChannelIndex(ch) }.getOrNull()
                rec("Equalizer", "ch$ch.limiter", "enabled=${plan.limiter} atk ${Limiter.ATTACK} rel ${Limiter.RELEASE} ratio ${Limiter.RATIO} thr ${Limiter.THRESHOLD}", lrc,
                    lb?.let { "enabled=${it.isEnabled} inUse=${it.isInUse} atk ${it.attackTime} rel ${it.releaseTime} ratio ${it.ratio} thr ${it.threshold}" } ?: "n/a",
                    lb != null && (lb.isEnabled != plan.limiter || !Diag.same(lb.threshold.toDouble(), Limiter.THRESHOLD.toDouble())))
            }
            last["Equalizer.dp"] = sig
        }.onFailure { notes += "EQ params: ${it.message}"; rec("Equalizer", "push", "-", "exception", it.message ?: "", true) }
    }

    /** Releases one slot's effect and creates it again; returns (old id, new id). The caller pushes the plan afterwards. */
    fun recreateSlot(i: Int): Pair<Int?, Int?> {
        val s = slots[i]
        val old = s.fx?.let { runCatching { it.id }.getOrNull() }
        EffectRegistry.release(s.fx)
        s.fx = null; forget(s.name); misses[i] = 0; lastEnableRc[i] = -1
        ensure()
        val new = s.fx?.let { runCatching { it.id }.getOrNull() }
        return old to new
    }

    /** State of each effect for the diagnostics export. */
    fun describe(): org.json.JSONObject {
        val arr = org.json.JSONArray()
        for (s in slots) {
            val o = org.json.JSONObject().put("name", s.name).put("created", s.fx != null).put("createError", s.error ?: org.json.JSONObject.NULL).put("requestedPriority", Int.MAX_VALUE)
            s.fx?.let { fx ->
                val si = slots.indexOf(s)
                o.put("heldId", runCatching { fx.id }.getOrNull() ?: org.json.JSONObject.NULL).put("lastDumpIds", org.json.JSONArray(lastDumpIds[si])).put("lastDumpMatchedId", lastDumpMatch[si] ?: org.json.JSONObject.NULL)
                    .put("watchdogMisses", misses[si]).put("lastEnableRc", lastEnableRc[si])
                o.put("id", runCatching { fx.id }.getOrNull() ?: org.json.JSONObject.NULL).put("hasControl", runCatching { fx.hasControl() }.getOrNull() ?: org.json.JSONObject.NULL)
                    .put("enabled", runCatching { fx.enabled }.getOrNull() ?: org.json.JSONObject.NULL)
                runCatching { fx.descriptor }.getOrNull()?.let { d -> o.put("descriptor", org.json.JSONObject().put("name", d.name).put("implementor", d.implementor).put("type", d.type.toString()).put("uuid", d.uuid.toString()).put("connectMode", d.connectMode)) }
            }
            arr.put(o)
        }
        return org.json.JSONObject().put("session", session).put("pkg", pkg).put("closedAt", closedAt).put("contested", contested)
            .put("fingerprint", fingerprint?.let { org.json.JSONObject().put("thread", it.thread ?: "").put("trackId", it.trackId ?: -1).put("sampleRate", it.sampleRate ?: -1) } ?: "none")
            .put("effects", arr).put("dynamicsProcessing", (dp.fx as? DynamicsProcessing)?.let { dpConfig(it) } ?: "not created")
    }

    /** The DynamicsProcessing configuration as the framework reports it. */
    fun dpConfig(fx: DynamicsProcessing): org.json.JSONObject {
        val root = org.json.JSONObject()
        val n = runCatching { fx.channelCount }.getOrDefault(-1)
        root.put("channelCount", n).put("variant", "FAVOR_FREQUENCY_RESOLUTION").put("requestedPreEqBands", 10).put("requestedMbcInUse", false).put("requestedPostEqInUse", false).put("requestedLimiterInUse", true)
        val chs = org.json.JSONArray()
        for (ch in 0 until maxOf(n, 0)) {
            val c = org.json.JSONObject().put("channel", ch)
            runCatching { c.put("inputGainDb", fx.getInputGainByChannelIndex(ch)) }
            runCatching {
                val e = fx.getPreEqByChannelIndex(ch); val bands = org.json.JSONArray()
                for (b in 0 until e.bandCount) { val bd = e.getBand(b); bands.put(org.json.JSONObject().put("band", b).put("cutoffHz", bd.cutoffFrequency).put("gainDb", bd.gain).put("enabled", bd.isEnabled)) }
                c.put("preEq", org.json.JSONObject().put("inUse", e.isInUse).put("enabled", e.isEnabled).put("bandCount", e.bandCount).put("bands", bands))
            }.onFailure { c.put("preEq", "error: ${it.message}") }
            runCatching { val m = fx.getMbcByChannelIndex(ch); c.put("mbc", org.json.JSONObject().put("inUse", m.isInUse).put("enabled", m.isEnabled).put("bandCount", m.bandCount)) }.onFailure { c.put("mbc", "not in use") }
            runCatching { val q = fx.getPostEqByChannelIndex(ch); c.put("postEq", org.json.JSONObject().put("inUse", q.isInUse).put("enabled", q.isEnabled).put("bandCount", q.bandCount)) }.onFailure { c.put("postEq", "not in use") }
            runCatching {
                val l = fx.getLimiterByChannelIndex(ch)
                c.put("limiter", org.json.JSONObject().put("inUse", l.isInUse).put("enabled", l.isEnabled).put("linkGroup", l.linkGroup).put("attackMs", l.attackTime).put("releaseMs", l.releaseTime)
                    .put("ratio", l.ratio).put("thresholdDb", l.threshold).put("postGainDb", l.postGain))
            }.onFailure { c.put("limiter", "error: ${it.message}") }
            chs.put(c)
        }
        return root.put("channels", chs)
    }

    /** Direct check of our own handle: control, enabled state and a cheap read. Null when healthy. */
    fun handleProblem(i: Int): String? {
        val s = slots[i]; val fx = s.fx ?: return null
        val ctl = runCatching { fx.hasControl() }.getOrDefault(false)
        if (!ctl) return "no control"
        if (wanted.getOrElse(i) { false }) {
            if (runCatching { fx.enabled }.getOrNull() != true) return "not enabled"
        }
        val read = runCatching {
            when (fx) {
                is DynamicsProcessing -> { fx.getInputGainByChannelIndex(0); true }
                is Virtualizer -> { fx.roundedStrength; true }
                else -> readInt(fx, if (s === loud) 0 else 0, if (s === loud) 4 else 2) != null
            }
        }.getOrDefault(false)
        return if (read) null else "read failed"
    }

    /** Slots we want running whose handle is unhealthy right now. */
    fun unhealthy(): List<Int> = slots.indices.filter { i -> wanted.getOrElse(i) { false } && slots[i].fx != null && handleProblem(i) != null || (slots[i].fx != null && lastEnableRc[i] == -5) }

    fun typeOf(i: Int): String? = slots[i].fx?.let { runCatching { it.descriptor.type.toString().lowercase() }.getOrNull() }

    fun hasControlAll(): Boolean = slots.filter { it.fx != null }.all { s -> runCatching { s.fx!!.hasControl() }.getOrDefault(false) }
    val anyCreated get() = slots.any { it.fx != null }
    val failed get() = slots.filter { it.fx == null && it.error != null }
    /** Creation failures worth reporting: a first few -3 results (no track on the session yet) are only retried. */
    val hardFailed get() = failed.filter { !(it.error!!.contains(Regex("-3\\b")) && it.attempts < 4) }
    val retrying get() = failed.isNotEmpty()

    fun release() {
        slots.forEach { s -> EffectRegistry.release(s.fx); s.fx = null }
    }
}
