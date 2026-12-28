package app.spaceeq.core

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer

/** The effects Tone holds on one audio session. */
const val SELF_MS = 1500L

class SessionChain(val session: Int, var pkg: String, private val myPid: Int) {
    class Slot(val name: String, var fx: AudioEffect? = null, var error: String? = null, var attempts: Int = 0)

    val reverb = Slot("Reverb"); val virt = Slot("Virtualizer"); val dp = Slot("Equalizer"); val loud = Slot("Loudness")
    val slots get() = listOf(dp, reverb, virt, loud)
    /** The reverb slot holds a PresetReverb, which takes a preset number instead of parameters. */
    var presetReverb = false; private set
    /** Whether a reverb this chain cannot create counts against the device. */
    var marksSupport = true

    /** Set when a CLOSE broadcast or a missing track starts the 15 s keep-alive; 0 while open. */
    @Volatile var closedAt = 0L
    /** True once an active media/game track from a regular app was seen: effects are kept 3 minutes instead of 15 s. */
    @Volatile var realMedia = false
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
    /** Creation failures already logged, so retries do not repeat them. */
    val failLogged = HashSet<String>()
    /** A route change happened while idle and has not been pushed yet. */
    @Volatile var stale = false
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
        if (!ReverbSupport.unavailable.value) {
            mk(reverb) { presetReverb = false; EffectIo.createReverb(session) }
            // only once the session is known to be good, so that an early refusal is not taken for a missing effect
            if (reverb.fx == null && reverb.error != null && (dp.fx != null || reverb.attempts >= 3)) otherReverb()?.let { made += it }
        }
        mk(virt) { EffectIo.createVirtualizer(session) }
        mk(loud) { EffectIo.createLoudness(session) }
        return made
    }

    /** Any other insert reverb the device has; returns the slot name when one was created. */
    private fun otherReverb(): String? {
        val original = reverb.error
        val attempts = reverb.attempts
        for (c in ReverbFallback.candidates(ReverbSupport.describe(session, pkg))) {
            presetReverb = c.preset
            create(reverb) { EffectIo.createGeneric(c.type, c.uuid, Int.MAX_VALUE, session) }
            if (reverb.fx != null) {
                forget(reverb.name)
                ReassertLog.add("reverb", session, pkg, "using ${c.name} instead of the environmental reverb", original ?: "")
                return reverb.name
            }
        }
        presetReverb = false
        reverb.error = original; reverb.attempts = attempts
        if (marksSupport && dp.fx != null && attempts >= 3) ReverbSupport.mark(session, pkg)
        return null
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
            if (presetReverb) plan.reverb?.takeIf { wanted[1] }?.let { p ->
                val n = ReverbFallback.insertPreset(p.decayMs, Engine.profile.value.space.room == RoomPreset.PLATE)
                if (changed("Reverb.preset", n.toString(), force)) {
                    val r = EffectIo.setParam(fx, EffectIo.i32(0), EffectIo.i16(n))
                    if (r != 0) notes += "reverb preset=$r" else last["Reverb.preset"] = n.toString()
                    rec("Reverb", "preset", n.toString(), r.toString(), readInt(fx, 0, 2)?.toString() ?: "n/a", false)
                }
            } else plan.reverb?.takeIf { wanted[1] }?.let { p ->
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
                    var r = runCatching { fx.setEnabled(wanted[i]) }.getOrDefault(-999)
                    // -5 (invalid operation) on a brand-new session means the mixer has not wired the effect in yet; two short retries avoid the repair cycle
                    var tries = 0
                    while (r == -5 && wanted[i] && tries < 2) { tries++; Thread.sleep(70); r = runCatching { fx.setEnabled(true) }.getOrDefault(-999) }
                    lastEnableRc[i] = r
                    val en = runCatching { fx.enabled }.getOrNull()
                    if (r != AudioEffect.SUCCESS) notes += "${s.name} enable=$r" else last["${s.name}.enabled"] = wanted[i].toString()
                    rec(s.name, "enabled", wanted[i].toString(), r.toString(), "enabled=$en hasControl=${runCatching { fx.hasControl() }.getOrNull()}", en != null && en != wanted[i])
                }
            }
        }
        return notes
    }

    private fun f1(v: Float) = "%.1f".format(v)

    private fun pushDp(fx: DynamicsProcessing, plan: EffectPlan, notes: MutableList<String>, force: Boolean) {
        runCatching {
            for (ch in 0 until 2) {
                val g = plan.inputGainsDb[ch].coerceIn(-60f, 30f)
                val key = "Equalizer.in$ch"
                if (!changed(key, g.toString(), force)) continue
                fx.setInputGainbyChannel(ch, g)
                val rb = runCatching { fx.getInputGainByChannelIndex(ch) }.getOrNull()
                last[key] = g.toString()
                rec("Equalizer", "inputGainDb ch$ch", g.toString(), "0", rb?.toString() ?: "n/a", rb != null && !Diag.same(rb.toDouble(), g.toDouble()))
            }
            pushEqStage(fx, true, plan.eqGains, plan.eqStageOn, notes, force)
            pushEqStage(fx, false, plan.postGains, plan.postStageOn, notes, force)
            pushMbc(fx, plan.mbc, notes, force)
            pushLimiter(fx, plan, notes, force)
        }.onFailure { notes += "EQ params: ${it.message}"; rec("Equalizer", "push", "-", "exception", it.message ?: "", true) }
    }

    /**
     * One 30-band EQ stage. The first write (and any stage enable change) writes cutoffs, enables and gains for every band;
     * afterwards only bands whose gain changed are written, which keeps a slider drag cheap.
     */
    private fun pushEqStage(fx: DynamicsProcessing, pre: Boolean, gains: FloatArray, on: Boolean, notes: MutableList<String>, force: Boolean) {
        val w = if (pre) "pre" else "post"
        val label = if (pre) "preEq" else "postEq"
        fun getEq(ch: Int) = if (pre) fx.getPreEqByChannelIndex(ch) else fx.getPostEqByChannelIndex(ch)
        fun setEq(ch: Int, e: DynamicsProcessing.Eq) = if (pre) fx.setPreEqByChannelIndex(ch, e) else fx.setPostEqByChannelIndex(ch, e)
        fun getBand(ch: Int, b: Int) = if (pre) fx.getPreEqBandByChannelIndex(ch, b) else fx.getPostEqBandByChannelIndex(ch, b)
        fun setBand(ch: Int, b: Int, e: DynamicsProcessing.EqBand) = if (pre) fx.setPreEqBandByChannelIndex(ch, b, e) else fx.setPostEqBandByChannelIndex(ch, b, e)
        val n = Grid.N
        val full = changed("Equalizer.$w.stage", on.toString(), force) || last["Equalizer.$w.init"] == null
        val dirty = (0 until n).filter { changed("Equalizer.$w.b$it", gains[it].toString(), force) }
        if (!full && (dirty.isEmpty() || !on)) return
        var rc = "0"
        try {
            if (full) {
                for (ch in 0 until 2) {
                    val eq = getEq(ch)
                    eq.isEnabled = on
                    for (b in 0 until n) { val band = eq.getBand(b); band.isEnabled = true; band.cutoffFrequency = Grid.EDGES[b]; band.gain = gains[b] }
                    setEq(ch, eq)
                }
                last["Equalizer.$w.init"] = "1"; last["Equalizer.$w.stage"] = on.toString()
                for (b in 0 until n) last["Equalizer.$w.b$b"] = gains[b].toString()
            } else {
                for (b in dirty) {
                    for (ch in 0 until 2) { val band = getBand(ch, b); band.gain = gains[b]; setBand(ch, b, band) }
                    last["Equalizer.$w.b$b"] = gains[b].toString()
                }
            }
        } catch (t: Throwable) { rc = "exception ${t.message}"; notes += "$label: ${t.message}"; last.remove("Equalizer.$w.init") }
        val back = runCatching { getEq(0) }.getOrNull()
        var bad = 0
        if (back != null) for (b in 0 until n) { val bb = back.getBand(b); if (!Diag.same(bb.gain.toDouble(), gains[b].toDouble())) bad++ }
        val pk = gains.indices.maxByOrNull { gains[it] } ?: 0
        rec("Equalizer", "$label ${if (full) "all $n bands" else "${dirty.size} bands"}", "enabled=$on peak ${f1(gains[pk])} dB @ ${Grid.CENTERS[pk]} Hz, min ${f1(gains.min())} dB", rc,
            back?.let { "enabled=${it.isEnabled} inUse=${it.isInUse} mismatches=$bad" } ?: "n/a", rc != "0" || (back != null && (bad > 0 || back.isEnabled != on)))
    }

    private fun mbcSig(m: MbcPlan) = m.on.toString() + m.bands.joinToString("|") { "${it.enabled},${it.cutoffHz},${it.attackMs},${it.releaseMs},${it.ratio},${it.thresholdDb},${it.kneeDb},${it.noiseGateDb},${it.expanderRatio},${it.preGainDb},${it.postGainDb}" }

    private fun pushMbc(fx: DynamicsProcessing, m: MbcPlan, notes: MutableList<String>, force: Boolean) {
        if (!changed("Equalizer.mbc", mbcSig(m), force)) return
        var rc = "0"
        try {
            for (ch in 0 until 2) {
                val mbc = fx.getMbcByChannelIndex(ch)
                mbc.isEnabled = m.on
                for ((i, bp) in m.bands.withIndex()) {
                    if (i >= mbc.bandCount) break
                    val b = mbc.getBand(i)
                    b.isEnabled = bp.enabled; b.cutoffFrequency = bp.cutoffHz; b.attackTime = bp.attackMs; b.releaseTime = bp.releaseMs
                    b.ratio = bp.ratio; b.threshold = bp.thresholdDb; b.kneeWidth = bp.kneeDb; b.noiseGateThreshold = bp.noiseGateDb
                    b.expanderRatio = bp.expanderRatio; b.preGain = bp.preGainDb; b.postGain = bp.postGainDb
                }
                fx.setMbcByChannelIndex(ch, mbc)
            }
            last["Equalizer.mbc"] = mbcSig(m)
        } catch (t: Throwable) { rc = "exception ${t.message}"; notes += "MBC: ${t.message}" }
        val back = runCatching { fx.getMbcByChannelIndex(0) }.getOrNull()
        val written = m.bands.joinToString(" ") { if (it.enabled) "[${it.ratio.let { r -> f1(r) }}:1 @ ${f1(it.thresholdDb)} dB, pre ${f1(it.preGainDb)}, post ${f1(it.postGainDb)}]" else "[off]" }
        var bad = false
        if (back != null) m.bands.forEachIndexed { i, bp -> if (i < back.bandCount) { val bb = back.getBand(i); if (bb.isEnabled != bp.enabled || (bp.enabled && !Diag.same(bb.threshold.toDouble(), bp.thresholdDb.toDouble()))) bad = true } }
        rec("Equalizer", "mbc ${m.bands.size} bands", "enabled=${m.on} $written", rc, back?.let { "enabled=${it.isEnabled} inUse=${it.isInUse}" } ?: "n/a", rc != "0" || bad || (back != null && back.isEnabled != m.on))
    }

    private fun pushLimiter(fx: DynamicsProcessing, plan: EffectPlan, notes: MutableList<String>, force: Boolean) {
        val c = plan.limiterCfg
        if (!changed("Equalizer.limiter", "${plan.limiter}/${c}", force)) return
        for (ch in 0 until 2) {
            val lim = fx.getLimiterByChannelIndex(ch)
            lim.isEnabled = plan.limiter
            lim.attackTime = c.attackMs; lim.releaseTime = c.releaseMs; lim.ratio = c.ratio; lim.threshold = c.thresholdDb; lim.postGain = c.postGainDb
            var lrc = "0"
            try { fx.setLimiterByChannelIndex(ch, lim) } catch (t: Throwable) { lrc = "exception ${t.message}"; notes += "limiter ch$ch: ${t.message}" }
            val lb = runCatching { fx.getLimiterByChannelIndex(ch) }.getOrNull()
            rec("Equalizer", "ch$ch.limiter", "enabled=${plan.limiter} atk ${c.attackMs} rel ${c.releaseMs} ratio ${c.ratio} thr ${c.thresholdDb}", lrc,
                lb?.let { "enabled=${it.isEnabled} inUse=${it.isInUse} atk ${it.attackTime} rel ${it.releaseTime} ratio ${it.ratio} thr ${it.threshold}" } ?: "n/a",
                lb != null && (lb.isEnabled != plan.limiter || !Diag.same(lb.threshold.toDouble(), c.thresholdDb.toDouble())))
        }
        last["Equalizer.limiter"] = "${plan.limiter}/${c}"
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
        root.put("channelCount", n).put("variant", "FAVOR_FREQUENCY_RESOLUTION").put("requestedPreEqBands", Grid.N).put("requestedMbcBands", MbcMath.CUTOFFS.size).put("requestedPostEqBands", Grid.N).put("requestedLimiterInUse", true)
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
