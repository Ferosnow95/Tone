package app.spaceeq.core

/** A chain kept for a session that has no active track. */
data class IdleChain(val session: Int, val pkg: String, val idleSince: Long)

/** How many idle chains are worth keeping. Each one holds effects the system may refuse to a new session. */
object ChainPolicy {
    const val MAX_IDLE = 2
    const val MAX_IDLE_PER_PKG = 1

    /** Sessions to release, oldest first, so that both limits hold. Only idle chains may be passed in. */
    fun evictions(idle: List<IdleChain>): List<Int> {
        val perPkg = HashMap<String, Int>()
        var kept = 0
        val out = ArrayList<Int>()
        for (c in idle.sortedByDescending { it.idleSince }) {
            val n = perPkg[c.pkg] ?: 0
            if (kept < MAX_IDLE && n < MAX_IDLE_PER_PKG) { kept++; perPkg[c.pkg] = n + 1 } else out += c.session
        }
        return out.asReversed()
    }
}
