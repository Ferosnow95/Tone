package app.spaceeq.core

/** Result of looking for one of our effects in the audio_flinger dump. */
data class EffectCheck(val present: Boolean, val enabled: Boolean?, val weHaveControl: Boolean, val holderPid: Int?, val matchedId: Int? = null, val dumpIds: List<Int> = emptyList()) {
    val healthyWhenWanted get() = present && enabled == true && weHaveControl
}

object Verify {
    fun check(af: AfDump, effectId: Int, myPid: Int): EffectCheck {
        val e = af.effects.firstOrNull { it.id == effectId } ?: return EffectCheck(false, null, false, null)
        val mine = e.clients.firstOrNull { it.pid == myPid }
        val other = e.clients.firstOrNull { it.control && it.pid != myPid }
        return EffectCheck(true, e.enabled, mine?.control == true, other?.pid)
    }

    /**
     * Finds our effect in the dump by the exact id we hold. If that id is missing, [EffectCheck.dumpIds] lists other
     * instances of the same type that our pid holds on the session: those are leaks, never a healthy match.
     */
    fun locate(af: AfDump, heldId: Int?, session: Int, typeUuid: String?, myPid: Int): EffectCheck {
        val mine = af.effects.filter { it.session == session && it.clients.any { c -> c.pid == myPid } && (typeUuid == null || it.type.equals(typeUuid, true)) }
        val ids = mine.mapNotNull { it.id }
        val e = af.effects.firstOrNull { it.id == heldId && heldId != null && (it.session == session || it.session == null) }
            ?: return EffectCheck(false, null, false, null, null, ids)
        val me = e.clients.firstOrNull { it.pid == myPid }
        val other = e.clients.firstOrNull { it.control && it.pid != myPid }
        return EffectCheck(true, e.enabled, me?.control == true, other?.pid, e.id, ids)
    }

    /** Package behind a pid: Global session refs first, then the caller-supplied lookup. */
    fun holderName(af: AfDump, pid: Int, byPid: (Int) -> String?): String {
        val n = af.pkgForPid(pid)
        return if (n != null && n.contains('.') && !n.startsWith("android.uid")) n else byPid(pid) ?: n ?: "pid $pid"
    }
}

/** What identifies where a session is currently being mixed; any change means the chain may have been moved. */
data class Fingerprint(val thread: String?, val trackId: Int?, val sampleRate: Int?)

object FingerprintParse {
    private val trackIdRe = Regex("""^\s*(?:[A-Za-z]\w*\s+)?(\d+)\s+(yes|no)\s""")
    private val sRateRe = Regex("""\s(\d{4,6})\s+\d+\s+\S+\s+\d+\s""")

    fun forSession(af: AfDump, session: Int): Fingerprint? {
        for (t in af.threads) {
            val tr = t.tracks.firstOrNull { it.session == session && it.active } ?: continue
            val id = trackIdRe.find(tr.line)?.groupValues?.get(1)?.toIntOrNull()
            val sr = t.sampleRate ?: sRateRe.find(tr.line)?.groupValues?.get(1)?.toIntOrNull()
            return Fingerprint(t.name ?: t.header.take(40), id, sr)
        }
        return null
    }
}
