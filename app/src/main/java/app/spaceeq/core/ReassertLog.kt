package app.spaceeq.core

import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

data class LogEntry(val ts: Long, val session: Int?, val pkg: String?, val kind: String, val reason: String, val detail: String = "") {
    fun line(): String {
        val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(ts))
        return "$t  ${kind.padEnd(9)} ${session?.let { "s$it" } ?: "-"} ${pkg?.split('.')?.takeLast(2)?.joinToString(".") ?: ""}  $reason${if (detail.isNotEmpty()) "  [$detail]" else ""}"
    }
}

/** Ring buffer of every re-assert, create, release and conflict event, for the Pipeline screen and export. */
object ReassertLog {
    private const val CAP = 400
    private val q = ArrayDeque<LogEntry>()
    val entries = MutableStateFlow<List<LogEntry>>(emptyList())

    @Synchronized
    fun add(kind: String, session: Int?, pkg: String?, reason: String, detail: String = "") {
        if (q.size >= CAP) q.removeFirst()
        q.addLast(LogEntry(System.currentTimeMillis(), session, pkg, kind, reason, detail))
        entries.value = q.toList()
    }

    @Synchronized fun clear() { q.clear(); entries.value = emptyList() }

    fun export(): String = "Tone event log\n" + entries.value.joinToString("\n") { it.line() }
}
