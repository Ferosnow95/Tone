package app.spaceeq.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** An output a profile can be assigned to. [key] matches RouteInfo.key; a typed name is matched by name. */
data class DeviceChoice(val key: String, val name: String, val note: String)

/** A headphone profile saved for one output (by Bluetooth address, or name). */
data class AutoEqAssign(val key: String, val deviceName: String, val profile: AutoEqProfile)

object AutoEqStore {
    fun toJson(m: Map<String, AutoEqAssign>): String {
        val o = JSONObject()
        for ((k, a) in m) o.put(k, JSONObject().put("device", a.deviceName).put("profile", ProfileJson.autoEq(a.profile)))
        return o.toString()
    }

    fun fromJson(s: String?): Map<String, AutoEqAssign> {
        if (s.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(s); val out = LinkedHashMap<String, AutoEqAssign>()
            for (k in o.keys()) {
                val e = o.getJSONObject(k)
                val p = ProfileJson.autoEq(e.getJSONObject("profile")) ?: continue
                out[k] = AutoEqAssign(k, e.optString("device"), p)
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** The profile for an output: an exact key match first, then a saved device of the same name. */
    fun lookup(m: Map<String, AutoEqAssign>, r: RouteInfo): AutoEqAssign? {
        if (r.cls != DeviceClass.HEADPHONES) return null
        return m[r.key] ?: m.values.firstOrNull { it.deviceName.isNotBlank() && it.deviceName.equals(r.name, ignoreCase = true) }
    }
}

/** Downloads the AutoEq index and profiles from GitHub and keeps them on disk, so the picker and imports work offline afterwards. */
class AutoEqRepo(ctx: Context) {
    private val dir = File(ctx.filesDir, "autoeq").also { it.mkdirs() }
    private val indexFile = File(dir, "INDEX.md")
    @Volatile private var memo: List<AutoEqEntry>? = null

    fun cachedCount(): Int = memo?.size ?: 0
    fun hasIndex() = indexFile.exists() && indexFile.length() > 1000

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Tone-Android")
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** The index; from disk unless [refresh] or missing. A failed refresh falls back to the cached copy. */
    suspend fun index(refresh: Boolean = false): Result<List<AutoEqEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!refresh) memo?.let { return@runCatching it }
            if (!refresh && hasIndex()) return@runCatching AutoEqParser.parseIndex(indexFile.readText()).also { memo = it }
            val text = try { get(AutoEqParser.INDEX_URL) } catch (t: Throwable) {
                if (hasIndex()) return@runCatching AutoEqParser.parseIndex(indexFile.readText()).also { memo = it }
                throw t
            }
            val list = AutoEqParser.parseIndex(text)
            if (list.isEmpty()) error("index is empty")
            indexFile.writeText(text); memo = list; list
        }
    }

    private fun cacheFile(e: AutoEqEntry) = File(dir, "p_" + Integer.toHexString(e.rawPath.hashCode()) + ".txt")

    /** Fetches and parses one profile (ParametricEQ.txt), cached on disk. */
    suspend fun profile(e: AutoEqEntry): Result<AutoEqProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val f = cacheFile(e)
            val text = if (f.exists()) f.readText() else get(AutoEqParser.profileUrl(e)).also { f.writeText(it) }
            val (pre, filters) = AutoEqParser.parse(text) ?: error("no filters in profile")
            AutoEqProfile(e.name, e.source, e.path, pre, filters)
        }
    }
}

/** A DDC saved for one output, same keys as [AutoEqAssign]. */
data class DdcAssign(val key: String, val deviceName: String, val data: DdcData)

object DdcStore {
    fun toJson(m: Map<String, DdcAssign>): String {
        val o = JSONObject()
        for ((k, a) in m) o.put(k, JSONObject().put("device", a.deviceName).put("ddc", JSONObject().put("name", a.data.name).put("sr", a.data.sampleRate).put("sections", a.data.sections).put("gains", org.json.JSONArray(a.data.gains.map { it.toDouble() })).put("text", a.data.text)))
        return o.toString()
    }
    fun fromJson(s: String?): Map<String, DdcAssign> {
        if (s.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(s); val out = LinkedHashMap<String, DdcAssign>()
            for (k in o.keys()) { val e = o.getJSONObject(k); val d = ProfileJson.ddcFromJson(e.optJSONObject("ddc")) ?: continue; out[k] = DdcAssign(k, e.optString("device"), d) }
            out
        }.getOrDefault(emptyMap())
    }
    fun lookup(m: Map<String, DdcAssign>, r: RouteInfo): DdcAssign? {
        if (r.cls != DeviceClass.HEADPHONES) return null
        return m[r.key] ?: m.values.firstOrNull { it.deviceName.isNotBlank() && it.deviceName.equals(r.name, ignoreCase = true) }
    }
}

data class DdcEntry(val name: String, val repo: String, val path: String) {
    val label get() = name
    val sub get() = repo.substringBefore('/')
}

object DdcIndex {
    /** Collections the files come from; the shared ViPER4Android-Presets repo only publishes them inside release zips. */
    val REPOS = mapOf("j" to "jadilson12/Viper4Android-presets", "p" to "programminghoch10/ViPER4AndroidRepackaged")

    /** Lines of "key|path/to/file.vdc" (the bundled asset), or "owner/repo|path" once refreshed. */
    fun parse(text: String): List<DdcEntry> = text.lineSequence().mapNotNull { l ->
        val i = l.indexOf('|'); if (i <= 0) return@mapNotNull null
        val repo = REPOS[l.substring(0, i)] ?: l.substring(0, i).takeIf { '/' in it } ?: return@mapNotNull null
        val path = l.substring(i + 1).trim()
        if (!path.endsWith(".vdc", true)) return@mapNotNull null
        DdcEntry(path.substringAfterLast('/').removeSuffix(".vdc").removeSuffix(".VDC"), repo, path)
    }.toList()

    /** Paths of every .vdc blob in a GitHub git-trees response. */
    fun parseTree(json: String): List<String> = runCatching {
        val a = JSONObject(json).getJSONArray("tree")
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("type") == "blob" && it.optString("path").endsWith(".vdc", true) }.map { it.getString("path") }
    }.getOrDefault(emptyList())

    fun search(all: List<DdcEntry>, q: String, limit: Int = Int.MAX_VALUE): List<DdcEntry> {
        val w = q.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (w.isEmpty()) return all.sortedBy { it.name.lowercase() }.take(limit)
        return all.filter { e -> val h = e.name.lowercase(); w.all { it in h } }.sortedBy { it.name.length }.take(limit)
    }

    fun url(e: DdcEntry) = "https://raw.githubusercontent.com/${e.repo}/HEAD/" + e.path.split('/').joinToString("/") { Pct.encode(it) }
}

/** The DDC list (bundled snapshot, refreshable with one git-trees call per collection) and on-demand file downloads, cached on disk. */
class DdcRepo(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "ddc").also { it.mkdirs() }
    private val indexFile = File(dir, "index.txt")
    @Volatile private var memo: List<DdcEntry>? = null

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Tone-Android")
        try { if (c.responseCode != 200) error("HTTP ${c.responseCode}"); return c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    suspend fun index(refresh: Boolean = false): Result<List<DdcEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!refresh) memo?.let { return@runCatching it }
            if (refresh) {
                val lines = ArrayList<String>(); val seen = HashSet<String>()
                for (repo in DdcIndex.REPOS.values) {
                    for (p in DdcIndex.parseTree(get("https://api.github.com/repos/$repo/git/trees/HEAD?recursive=1"))) if (seen.add(p.substringAfterLast('/').lowercase())) lines += "$repo|$p"
                }
                if (lines.isEmpty()) error("no files listed")
                indexFile.writeText(lines.joinToString("\n"))
            }
            val text = if (indexFile.exists()) indexFile.readText() else ctx.assets.open("ddc_index.txt").bufferedReader().use { it.readText() }
            DdcIndex.parse(text).also { memo = it }
        }
    }

    suspend fun load(e: DdcEntry): Result<DdcData> = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(dir, "f_" + Integer.toHexString((e.repo + e.path).hashCode()) + ".vdc")
            val text = if (f.exists()) f.readText() else get(DdcIndex.url(e)).also { f.writeText(it) }
            DdcParser.parse(e.name, text) ?: error("not a usable .vdc file")
        }
    }
}
