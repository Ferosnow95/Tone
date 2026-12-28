package app.spaceeq.capture

/** Pure helpers for starting a capture and for saying why it could not start. */
object CaptureDiag {
    const val LOG_LINES = 12
    private val AUDIO_TAGS = Regex("""\s[VDIWEF]\s+(AudioRecord|AudioFlinger|APM[_:][\w:]*|AudioPolicyInt\w*|ServiceUtilities)\s*:""")

    /** The last few audio lines of a `logcat -v threadtime` dump. */
    fun pickLines(lines: List<String>, max: Int = LOG_LINES): List<String> = lines.filter { AUDIO_TAGS.containsMatchIn(it) }.takeLast(max)

    /** The order in which to try [count] ways of recording: the one that worked last time first. */
    fun attemptOrder(preferred: Int, count: Int): List<Int> =
        if (preferred !in 0 until count) (0 until count).toList() else listOf(preferred) + (0 until count).filter { it != preferred }
}
