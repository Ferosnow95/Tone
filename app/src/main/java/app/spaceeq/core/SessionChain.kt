package app.spaceeq.core

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer

/** The effects Space EQ holds on one audio session. */
class SessionChain(val session: Int, var pkg: String, private val myPid: Int) {
    class Slot(val name: String, var fx: AudioEffect? = null, var error: String? = null)

    val reverb = Slot("Reverb"); val virt = Slot("Virtualizer"); val dp = Slot("Equalizer"); val loud = Slot("Loudness")
    val slots get() = listOf(dp, reverb, virt, loud)

    /** Set when a CLOSE broadcast or a missing track starts the 15 s keep-alive; 0 while open. */
    @Volatile var closedAt = 0L
    @Volatile var fingerprint: Fingerprint? = null
    @Volatile var holdOffUntil = 0L
    @Volatile var contested = false
    val lossTimes = ArrayDeque<Long>()
    var wanted = BooleanArray(4)

    /** Called from effect callbacks: (chain, reason). */
    var onTrouble: (SessionChain, String) -> Unit = { _, _ -> }

    private fun create(slot: Slot, make: () -> AudioEffect) {
        if (slot.fx != null) return
        try {
            val fx = make()
            fx.setControlStatusListener { _, granted -> if (!granted) onTrouble(this, "control lost (${slot.name})") }
            fx.setEnableStatusListener { _, enabled ->
                val w = wanted.getOrElse(slots.indexOf(slot)) { false }
                if (!enabled && w) onTrouble(this, "enable lost (${slot.name})")
            }
            slot.fx = fx; slot.error = null
        } catch (t: Throwable) {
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
            if (f != null && dead(f)) { runCatching { f.release() }; s.fx = null }
        }
        fun mk(s: Slot, make: () -> AudioEffect) { if (s.fx == null) { create(s, make); if (s.fx != null) made += s.name } }
        mk(dp) { EffectIo.createDynamics(session) }
        mk(reverb) { EffectIo.createReverb(session) }
        mk(virt) { EffectIo.createVirtualizer(session) }
        mk(loud) { EffectIo.createLoudness(session) }
        return made
    }

    /** Pushes every parameter and the enabled state of every effect. Returns notes for failed calls. */
    fun push(plan: EffectPlan): List<String> {
        val notes = ArrayList<String>()
        wanted = booleanArrayOf(true, plan.reverb != null, plan.virt != null, plan.loudnessMb != null)
        (dp.fx as? DynamicsProcessing)?.let { fx ->
            runCatching {
                fx.setInputGainAllChannelsTo(plan.preampDb)
                for (ch in 0 until 2) {
                    val eq = fx.getPreEqByChannelIndex(ch)
                    eq.isEnabled = true
                    for (b in 0 until 10) { val band = eq.getBand(b); band.isEnabled = true; band.cutoffFrequency = plan.eqEdges[b]; band.gain = plan.eqGains[b] }
                    fx.setPreEqByChannelIndex(ch, eq)
                    val lim = fx.getLimiterByChannelIndex(ch)
                    lim.isEnabled = plan.limiter
                    lim.attackTime = 3f; lim.releaseTime = 80f; lim.ratio = 12f; lim.threshold = -2f; lim.postGain = 0f
                    fx.setLimiterByChannelIndex(ch, lim)
                }
            }.onFailure { notes += "EQ params: ${it.message}" }
        }
        reverb.fx?.let { fx ->
            plan.reverb?.let { p -> ReverbWire.writes(p).forEach { (k, v) -> val r = EffectIo.setParam(fx, k, v); if (r != 0) notes += "reverb param ${k[0]}=$r" } }
        }
        (virt.fx as? Virtualizer)?.let { fx ->
            plan.virt?.let { p ->
                runCatching {
                    @Suppress("DEPRECATION")
                    fx.forceVirtualizationMode(if (p.binaural) Virtualizer.VIRTUALIZATION_MODE_BINAURAL else Virtualizer.VIRTUALIZATION_MODE_TRANSAURAL)
                    fx.setStrength(p.strength.toShort())
                }.onFailure { notes += "virtualizer: ${it.message}" }
            }
        }
        loud.fx?.let { fx -> plan.loudnessMb?.let { mb -> val (k, v) = ReverbWire.loudnessWrite(mb); val r = EffectIo.setParam(fx, k, v); if (r != 0) notes += "loudness=$r" } }
        slots.forEachIndexed { i, s ->
            s.fx?.let { fx -> val r = runCatching { fx.setEnabled(wanted[i]) }.getOrDefault(-999); if (r != AudioEffect.SUCCESS) notes += "${s.name} enable=$r" }
        }
        return notes
    }

    fun hasControlAll(): Boolean = slots.filter { it.fx != null }.all { s -> runCatching { s.fx!!.hasControl() }.getOrDefault(false) }
    val anyCreated get() = slots.any { it.fx != null }
    val failed get() = slots.filter { it.fx == null && it.error != null }

    fun release() {
        slots.forEach { s -> s.fx?.let { runCatching { it.setEnabled(false) }; runCatching { it.release() } }; s.fx = null }
    }
}
