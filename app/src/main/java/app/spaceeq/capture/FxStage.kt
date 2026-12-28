package app.spaceeq.capture

import app.spaceeq.core.FxId
import app.spaceeq.core.FxState
import app.spaceeq.core.FxStatus
import app.spaceeq.core.LiveProgConfig
import me.timschneeberger.rootlessjamesdsp.interop.JamesDspWrapper
import kotlin.math.abs

/**
 * The extra effects of one capture engine. [apply] and the setters belong to the control thread; [filter] and
 * [guard] to the audio thread, which never allocates or waits here.
 */
class FxStage {
    // ------------------------------------------------------------ control thread

    private val none = BiquadBank(emptyList(), emptyList())
    @Volatile private var wanted = none
    private var attenuation = -1.0
    private var scriptResult: Pair<Int, String?>? = null

    val callbacks = object : JamesDspWrapper.JamesDspCallbacks {
        override fun onLiveprogOutput(message: String) {}
        override fun onLiveprogExec(id: String) {}
        override fun onLiveprogResult(resultCode: Int, id: String, errorMessage: String?) { scriptResult = resultCode to errorMessage }
        override fun onVdcParseError() {}
    }

    /** Whether going from [old] to [new] switches or reloads something big enough to need a fade. */
    fun needsFade(old: FxPlan?, new: FxPlan): Boolean {
        if (old == null) return false
        return old.ddc != new.ddc || old.scripts != new.scripts ||
            (old.compander == null) != (new.compander == null) || old.compander?.granularity != new.compander?.granularity ||
            old.compander?.resolution != new.compander?.resolution || old.compander?.timeConstant != new.compander?.timeConstant ||
            (old.tube == null) != (new.tube == null) || (old.virtualBass == null) != (new.virtualBass == null) ||
            (old.loudness == null) != (new.loudness == null) ||
            (old.safety == null) != (new.safety == null)
    }

    fun apply(h: Long, old: FxPlan?, new: FxPlan) {
        if (old == null || old.hearing != new.hearing) FxStatus.set(FxId.HEARING, if (new.hearing) FxState.Ok else new.notes[FxId.HEARING])
        if (old == null || old.left != new.left || old.right != new.right) {
            val bank = BiquadBank(new.left.map { it.toDoubleArray() }, new.right.map { it.toDoubleArray() })
            bank.carry(wanted)
            wanted = if (bank.empty) none else bank
        }
        fun <T> change(id: FxId, a: (FxPlan) -> T, call: (T) -> Boolean) {
            val v = a(new)
            if (old != null && a(old) == v) return
            // a new engine has everything off already
            if (old == null && v == null) { FxStatus.set(id, new.notes[id]); return }
            val ok = runCatching { call(v) }
            FxStatus.set(id, when {
                ok.isFailure -> FxState.Unavailable(ok.exceptionOrNull().toString())
                ok.getOrThrow() == false -> FxState.Failed("the engine refused these settings")
                v == null -> new.notes[id]
                else -> FxState.Ok
            })
        }
        change(FxId.DDC, { it.ddc }) { text ->
            val ok = JamesDspWrapper.setVdc(h, text != null, text ?: "")
            if (!ok && text != null) FxStatus.block(FxId.DDC, text.hashCode(), "the engine could not load this .vdc file")
            ok
        }
        change(FxId.COMPANDER, { it.compander }) { c ->
            val bands = DoubleArray(14) { i -> if (c == null) 0.0 else (if (i < 7) c.freqs[i] else c.gains[i - 7]).toDouble() }
            JamesDspWrapper.setCompander(h, c != null, c?.timeConstant ?: 0.22f, c?.granularity ?: 2, c?.resolution ?: 0, bands)
        }
        change(FxId.TUBE, { it.tube }) { db -> JamesDspWrapper.setVacuumTube(h, db != null, db ?: 0f) }
        change(FxId.VIRTUAL_BASS, { it.virtualBass }) { v -> JamesDspWrapper.setVirtualBass(h, v != null, v?.strength ?: 0f, v?.cutoffHz ?: 85f) }
        change(FxId.DYN_LOUDNESS, { it.loudness }) { l -> JamesDspWrapper.setDynamicLoudness(h, l != null, l?.referenceDb ?: 80.0, l?.strength ?: 0.0) }
        change(FxId.EAR_SAFETY, { it.safety }) { s ->
            val ok = JamesDspWrapper.setEarSafety(h, s != null, s?.autoGuard ?: false, s?.spikeGuard ?: false, s?.maxSplDb ?: 100.0, s?.ceilingDba ?: 82.0)
            JamesDspWrapper.setEarSafetySpeakerPaused(h, s?.paused ?: false)
            ok
        }
        scripts(h, old, new)
        for ((id, note) in new.notes) FxStatus.set(id, note)
        if (old != null) for (id in old.notes.keys - new.notes.keys) if (FxStatus.flow.value[id] == old.notes[id]) FxStatus.set(id, null)
        FxStatus.set(FxId.PARAMETRIC, if (new.parametric) FxState.Ok else null)
    }

    /** Only the slots whose script changed are sent again, so the others keep running as they were. */
    private fun scripts(h: Long, old: FxPlan?, new: FxPlan) {
        for (slot in 0 until SLOTS) {
            val s = new.scripts[slot]
            // a new engine has every slot empty already
            if (old?.scripts?.get(slot) == s) continue
            if (s == null) runCatching { JamesDspWrapper.setLiveprog(h, slot, false, "", "") }
            else runCatching { script(h, slot, s) }.onFailure { FxStatus.setScript(s.id, FxState.Unavailable(it.toString())) }
        }
        val running = new.scripts.values.map { it.id }.toSet()
        // one that did not compile keeps reporting why
        for (id in FxStatus.scripts.value.keys - running - new.scriptNotes.keys) FxStatus.setScript(id, null)
        for ((id, note) in new.scriptNotes) FxStatus.setScript(id, note)
    }

    private fun script(h: Long, slot: Int, s: ScriptPlan) {
        scriptResult = null
        val sent = JamesDspWrapper.setLiveprog(h, slot, true, s.id, s.text)
        val (code, message) = scriptResult ?: (0 to "the script is empty")
        if (sent && code > 0) { FxStatus.setScript(s.id, FxState.Ok); return }
        JamesDspWrapper.setLiveprog(h, slot, false, "", "")
        val why = message ?: scriptError(code)
        FxStatus.blockScript(s.id, s.text.hashCode(), why)
        FxStatus.setScript(s.id, FxState.Failed(why))
    }

    /** Reports and blocks each script the engine switched off for giving invalid samples. */
    fun checkScripts(h: Long, current: Map<Int, ScriptPlan>) {
        for ((slot, s) in current) {
            if (!JamesDspWrapper.takeLiveprogInvalid(h, slot)) continue
            val why = "the script produced invalid audio and was switched off"
            FxStatus.blockScript(s.id, s.text.hashCode(), why)
            FxStatus.setScript(s.id, FxState.Failed(why))
        }
    }

    /** Media volume below full, in dB (0 or positive), for the loudness curve and the level estimate. */
    fun setVolume(h: Long, loudnessDb: Double, safetyDb: Double) {
        val key = loudnessDb * 1000 + safetyDb
        if (key == attenuation) return
        attenuation = key
        JamesDspWrapper.setDynamicLoudnessVolumeAttenuation(h, loudnessDb)
        JamesDspWrapper.setEarSafetyVolume(h, -safetyDb)
    }

    // ------------------------------------------------------------ audio thread

    private var current = none
    private var previous = none
    private var old = 0f
    private val scratch = FloatArray(CaptureEngine.SAMPLES)

    /** Parametric and AutoEQ filters, in place; a new set is crossfaded in. */
    fun filter(buf: FloatArray, frames: Int) {
        val w = wanted
        if (old <= 0f && w !== current) { previous = current; current = w; old = 1f }
        if (old > 0f) {
            buf.copyInto(scratch, 0, 0, frames * 2)
            previous.process(scratch, frames)
            current.process(buf, frames)
            old = BlockMath.crossfade(buf, scratch, frames, old, 0f, CaptureEngine.FADE)
        } else current.process(buf, frames)
    }

    /** Silences a block that holds anything not finite; returns false when it did. */
    fun guard(buf: FloatArray, frames: Int): Boolean {
        for (i in 0 until frames * 2) if (!(abs(buf[i]) <= MAX_SAMPLE)) {
            buf.fill(0f, 0, frames * 2)
            return false
        }
        return true
    }

    companion object {
        private const val MAX_SAMPLE = 1000f
        /** Depth surround's slot and the user's three. */
        private const val SLOTS = 1 + LiveProgConfig.MAX_STACK
        fun scriptError(code: Int) = when (code) {
            0 -> "the script has no @init section"
            -2 -> "the script has no @sample section"
            -1 -> "syntax error"
            else -> "the script could not be loaded (code $code)"
        }
    }
}
