package app.spaceeq.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** A LiveProg script for the picker. */
data class ScriptEntry(val id: String, val name: String, val blurb: String, val hidden: Boolean = false, val user: Boolean = false, val group: String = "")

/** Storage behind the extra effects: scripts, hearing results and the listening log. */
object FxRepo {
    private const val ASSETS = "Liveprog"
    private const val MAX_SCRIPT = 512 * 1024

    private lateinit var app: Context
    private val sp by lazy { app.getSharedPreferences("fx", Context.MODE_PRIVATE) }
    private val texts = ConcurrentHashMap<String, String>()
    /** Goes up when stored data that changes a plan changes. */
    val changes = MutableStateFlow(0)
    val hearing = MutableStateFlow<Map<String, HearingResult>>(emptyMap())
    val dose = MutableStateFlow(DoseSnapshot(0f, 0f, 0))
    private var log = DoseLog()
    private var savedAt = 0L

    @Synchronized fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        hearing.value = HearingStore.fromJson(sp.getString("hearing", null))
        log = DoseLog.fromJson(sp.getString("dose", null))
        dose.value = log.snapshot(today())
    }

    // ------------------------------------------------------------ scripts

    private fun userDir() = File(app.filesDir, "liveprog").also { it.mkdirs() }

    fun scripts(): List<ScriptEntry> = EelCatalog.all.map { ScriptEntry(it.id, it.name, it.blurb, it.hidden, group = it.group) } +
        userDir().listFiles().orEmpty().sortedBy { it.name }.map { f ->
            val desc = scriptText("user:${f.name}")?.let { EelParser.parse(it).description }.orEmpty()
            ScriptEntry("user:${f.name}", f.name.removeSuffix(".eel"), desc, user = true, group = "My scripts")
        }

    fun scriptText(id: String): String? {
        if (id.isEmpty()) return null
        texts[id]?.let { return it }
        val name = File(id.substringAfter(':')).name
        return runCatching {
            when {
                id.startsWith("builtin:") -> app.assets.open("$ASSETS/$name").use { it.readBytes().toString(Charsets.UTF_8) }
                id.startsWith("user:") -> File(userDir(), name).readText()
                else -> null
            }
        }.getOrNull()?.also { texts[id] = it }
    }

    /** The script's parameters with the values chosen in [chosen] filled in. */
    fun params(id: String, chosen: Map<String, Float>): List<EelParam> =
        scriptText(id)?.let { EelParser.parse(it).params.map { p -> chosen[p.key]?.let { v -> p.copy(value = p.clamp(v)) } ?: p } }.orEmpty()

    /** Copies a picked .eel file; returns its id, or null when it is not a usable script. */
    fun importScript(uri: Uri): String? = runCatching {
        val shown = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val name = File(shown ?: uri.lastPathSegment.orEmpty()).name
        if (!name.lowercase().endsWith(".eel")) return null
        val bytes = app.contentResolver.openInputStream(uri)!!.use { i ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() <= MAX_SCRIPT) { val n = i.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            out.toByteArray()
        }
        if (bytes.size > MAX_SCRIPT || !String(bytes).let { "@init" in it && "@sample" in it }) return null
        File(userDir(), name).writeBytes(bytes)
        texts.remove("user:$name"); FxStatus.unblock(); changes.update { it + 1 }
        "user:$name"
    }.getOrNull()

    fun deleteScript(id: String) {
        if (!id.startsWith("user:")) return
        File(userDir(), File(id.substringAfter(':')).name).delete()
        texts.remove(id); changes.update { it + 1 }
    }

    // ------------------------------------------------------------ hearing

    fun hearingFor(key: String): HearingResult? = hearing.value[key]

    /** Saves (or with null forgets) the result for the output [key]. */
    fun saveHearing(key: String, result: HearingResult?) {
        hearing.update { if (result == null) it - key else it + (key to result) }
        sp.edit().putString("hearing", HearingStore.toJson(hearing.value)).apply()
        changes.update { it + 1 }
    }

    // ------------------------------------------------------------ listening log

    private fun today() = LocalDate.now().toEpochDay()

    @Synchronized fun record(seconds: Double, dba: Float, reductionDb: Float): DoseSnapshot {
        val day = today()
        log.add(day, seconds, dba)
        val s = log.snapshot(day, dba, reductionDb)
        dose.value = s
        if (System.currentTimeMillis() - savedAt > 15_000) saveDose()
        return s
    }

    @Synchronized fun saveDose() {
        if (!::app.isInitialized) return
        savedAt = System.currentTimeMillis()
        sp.edit().putString("dose", log.toJson()).apply()
    }

    /** 80 or 100 the first time that share of the week is passed on a day, else null. */
    @Synchronized fun reminder(s: DoseSnapshot): Int? {
        val level = if (s.weekPercent >= 100f) 100 else if (s.weekPercent >= 80f) 80 else return null
        val key = "reminded_$level"
        if (sp.getLong(key, -1) == today()) return null
        sp.edit().putLong(key, today()).apply()
        return level
    }

    @Synchronized fun resetDose() {
        log = DoseLog(); dose.value = log.snapshot(today())
        sp.edit().remove("dose").remove("reminded_80").remove("reminded_100").apply()
    }
}
