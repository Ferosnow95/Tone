package app.spaceeq.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class FxId(val label: String) {
    PARAMETRIC("Parametric EQ"), DDC("DDC"), COMPANDER("Compander"), TUBE("Vacuum tube"), VIRTUAL_BASS("Virtual bass"), DYN_LOUDNESS("Dynamic loudness"),
    HEARING("Hearing match"), EAR_SAFETY("Ear safety"), LIVEPROG("LiveProg"), ENGINE_REVERB("Engine reverb"), CONVOLVER("Convolver"), ENGINE("Capture engine"),
}

sealed class FxState {
    object Ok : FxState() { override fun toString() = "ok" }
    data class Unavailable(val why: String) : FxState()
    data class Failed(val error: String) : FxState()
}

/** What the capture engine last reported per effect. Written off the audio thread. */
object FxStatus {
    val flow = MutableStateFlow<Map<FxId, FxState>>(emptyMap())

    /** The same for each script, by its id: several share the one engine slot kind. */
    val scripts = MutableStateFlow<Map<String, FxState>>(emptyMap())
    private val blockedScripts = HashMap<String, Pair<Int, String>>()
    @Synchronized fun blockScript(id: String, key: Int, why: String) { blockedScripts[id] = key to why }
    @Synchronized fun blockedScript(id: String, key: Int): String? = blockedScripts[id]?.takeIf { it.first == key }?.second
    fun setScript(id: String, state: FxState?) {
        if (scripts.value[id] == state) return
        scripts.update { if (state == null) it - id else it + (id to state) }
        log("${FxId.LIVEPROG.label} ${id.substringAfter(':')}", state)
    }

    /** Settings that failed (a script text, a .vdc) and are not retried until they change. */
    private val blocked = HashMap<FxId, Pair<Int, String>>()
    @Synchronized fun block(id: FxId, key: Int, why: String) { blocked[id] = key to why }
    @Synchronized fun blockedReason(id: FxId, key: Int): String? = blocked[id]?.takeIf { it.first == key }?.second
    @Synchronized fun unblock() { blocked.clear(); blockedScripts.clear() }

    fun set(id: FxId, state: FxState?) {
        if (flow.value[id] == state) return
        flow.update { if (state == null) it - id else it + (id to state) }
        log(id.label, state)
    }
    private fun log(name: String, state: FxState?) {
        if (state != null && state != FxState.Ok)
            ReassertLog.add("effect", null, null, "$name: ${if (state is FxState.Unavailable) "unavailable" else "failed"}",
                (state as? FxState.Failed)?.error ?: (state as FxState.Unavailable).why)
    }
    fun clear() { flow.value = emptyMap(); scripts.value = emptyMap() }
}
