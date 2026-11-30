package app.spaceeq.core

import android.media.audiofx.AudioEffect
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every effect or tap this process creates is tracked here, and every release goes through here, so nothing can be
 * left holding control of a session after its owner forgot about it.
 */
object EffectRegistry {
    class Entry(
        val seq: Long, val fx: AudioEffect?, val session: Int, val type: String, val purpose: String,
        val createdAt: Long, val id: Int?, private val closer: (() -> Unit)?,
    ) {
        fun close() {
            val f = fx
            if (f != null) { runCatching { f.setEnabled(false) }; runCatching { f.release() } } else runCatching { closer?.invoke() }
        }
    }

    private var seq = 0L
    private val entries = LinkedHashMap<Long, Entry>()

    private fun typeOf(fx: AudioEffect) = runCatching { fx.descriptor.type.toString().lowercase() }.getOrDefault(fx.javaClass.simpleName)

    /** Registers an effect we just created; returns it unchanged. */
    @Synchronized fun <T : AudioEffect> track(fx: T, session: Int, purpose: String): T {
        val id = runCatching { fx.id }.getOrNull()
        entries[++seq] = Entry(seq, fx, session, typeOf(fx), purpose, System.currentTimeMillis(), id, null)
        return fx
    }

    /** Registers something that is not an AudioEffect (the Visualizer); [closer] releases it. Returns a handle for [untrack]. */
    @Synchronized fun trackOther(type: String, session: Int, purpose: String, closer: () -> Unit): Long {
        entries[++seq] = Entry(seq, null, session, type, purpose, System.currentTimeMillis(), null, closer); return seq
    }
    @Synchronized fun untrack(handle: Long) { entries.remove(handle) }

    /** Releases one effect and forgets it. Safe to call twice. */
    fun release(fx: AudioEffect?) {
        if (fx == null) return
        val e = synchronized(this) { entries.values.firstOrNull { it.fx === fx }?.also { entries.remove(it.seq) } }
        if (e != null) e.close() else { runCatching { fx.setEnabled(false) }; runCatching { fx.release() } }
    }

    @Synchronized fun live(): List<Entry> = entries.values.toList()
    @Synchronized fun count() = entries.size

    /** Effects of [type] on [session] other than [keep]. */
    @Synchronized fun others(session: Int, type: String?, keep: AudioEffect?): List<Entry> =
        entries.values.filter { it.fx != null && it.session == session && (type == null || it.type == type.lowercase()) && it.fx !== keep }

    fun releaseEntries(list: List<Entry>): Int { list.forEach { e -> synchronized(this) { entries.remove(e.seq) }; e.close() }; return list.size }

    fun releaseSession(session: Int): Int = releaseEntries(synchronized(this) { entries.values.filter { it.session == session && it.fx != null } })

    /** Releases every registered instance, taps included. */
    fun releaseAll(): Int = releaseEntries(live())

    fun toJson(): JSONArray {
        val now = System.currentTimeMillis()
        val arr = JSONArray()
        for (e in live()) arr.put(JSONObject().put("seq", e.seq).put("session", e.session).put("type", e.type).put("purpose", e.purpose).put("id", e.id ?: JSONObject.NULL).put("ageMs", now - e.createdAt))
        return arr
    }
}
