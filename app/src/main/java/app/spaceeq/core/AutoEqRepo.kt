package app.spaceeq.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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
