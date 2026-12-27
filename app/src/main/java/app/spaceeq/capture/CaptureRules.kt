package app.spaceeq.capture

/** When a running capture should stop, and when a new one may start. All times are uptime milliseconds. */
object CaptureRules {
    /** Capture stays up this long with nothing playing, so a short pause resumes processed. */
    const val IDLE_MS = 45_000L
    const val SILENT_MS = 3000L
    const val STALL_MS = 2500L
    /** Audio can flow this long before a playback reading notices it. */
    const val READING_LAG_MS = 2000L
    /** A playback reading must be this much newer than a session close to count. */
    const val CLOSE_SETTLE_MS = 500L

    enum class Verdict { KEEP, STALL, SILENT, IDLE }

    data class Run(
        val now: Long,
        val startedAt: Long,
        val lastBlockAt: Long,
        val lastSignalAt: Long,
        /** When the playback reading behind [activeSince] was taken. */
        val seenAt: Long,
        /** For each captured app that is playing: since when. Paused apps are not listed. */
        val activeSince: List<Long>,
        /** Last time any captured app was playing, or null. */
        val lastPlayedAt: Long?,
    )

    /**
     * A stall or digital silence counts only while something plays, measured from when it started playing and
     * confirmed by a playback reading taken after the limit. Silence means no signal at all since then.
     */
    fun verdict(r: Run): Verdict {
        for (playingSince in r.activeSince) {
            val since = maxOf(playingSince, r.startedAt)
            if (r.seenAt - maxOf(since, r.lastBlockAt) > STALL_MS) return Verdict.STALL
            if (r.lastSignalAt <= maxOf(r.startedAt, since - READING_LAG_MS) && r.seenAt - since > SILENT_MS) return Verdict.SILENT
        }
        val quietSince = maxOf(r.startedAt, r.lastPlayedAt ?: 0L, r.lastSignalAt)
        return if (r.activeSince.isEmpty() && r.now - quietSince >= IDLE_MS) Verdict.IDLE else Verdict.KEEP
    }

    /** False while the only reading that says "playing" is from around the time the app closed its session. */
    fun stillPlaying(closedAt: Long?, seenAt: Long): Boolean = closedAt == null || seenAt - closedAt >= CLOSE_SETTLE_MS
}
