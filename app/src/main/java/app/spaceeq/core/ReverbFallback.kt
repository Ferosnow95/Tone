package app.spaceeq.core

import android.media.audiofx.AudioEffect
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

/** What to use on a device whose environmental reverb cannot be created. */
object ReverbFallback {
    val TYPE_PRESET_REVERB: UUID = UUID.fromString("47382d60-ddd8-11db-bf3a-0002a5d5c51b")

    data class Desc(val name: String, val type: UUID, val uuid: UUID, val connectMode: String)
    data class Candidate(val name: String, val type: UUID, val uuid: UUID, val preset: Boolean)

    /** Insert reverbs worth trying: other environmental implementations first, then the preset reverb. */
    fun candidates(all: List<Desc>): List<Candidate> {
        val insert = all.filter { it.connectMode.equals("Insert", true) }
        return insert.filter { it.type == EffectIo.TYPE_ENV_REVERB && it.uuid != EffectIo.UUID_ENV_REVERB_INSERT }.map { Candidate(it.name, it.type, it.uuid, false) } +
            insert.filter { it.type == TYPE_PRESET_REVERB }.map { Candidate(it.name, it.type, it.uuid, true) }
    }

    /** android.media.audiofx.PresetReverb: 1 small room, 2 medium, 3 large, 4 medium hall, 5 large hall, 6 plate. */
    fun insertPreset(decayMs: Int, plate: Boolean): Int = when {
        plate -> 6
        decayMs < 700 -> 1
        decayMs < 1200 -> 2
        decayMs < 1700 -> 3
        decayMs < 2800 -> 4
        else -> 5
    }

    /** The same choice among libjamesdsp's presets. */
    fun nativePreset(decayMs: Int, plate: Boolean): Int = intArrayOf(7, 9, 11, 3, 5, 15)[insertPreset(decayMs, plate) - 1]
}

/** Whether this device has any reverb that attaches to an app's session. */
object ReverbSupport {
    val unavailable = MutableStateFlow(false)
    @Volatile var persist: (Boolean) -> Unit = {}
    private var described = false

    /** The device's reverb effects, written to the log the first time they are needed. */
    fun describe(session: Int, pkg: String): List<ReverbFallback.Desc> {
        val all = runCatching {
            AudioEffect.queryEffects().orEmpty().filter { it.type == EffectIo.TYPE_ENV_REVERB || it.type == ReverbFallback.TYPE_PRESET_REVERB }
                .map { ReverbFallback.Desc(it.name, it.type, it.uuid, it.connectMode) }
        }.getOrDefault(emptyList())
        if (!described) {
            described = true
            ReassertLog.add("reverb", session, pkg, "reverb effects on this device", all.joinToString("; ") { "${it.name} ${it.connectMode} ${it.uuid}" }.ifEmpty { "none" })
        }
        return all
    }

    fun mark(session: Int, pkg: String) {
        if (unavailable.value) return
        unavailable.value = true; persist(true)
        ReassertLog.add("reverb", session, pkg, "no reverb can be created on this device")
    }

    fun clear() { described = false; unavailable.value = false; persist(false) }
}
