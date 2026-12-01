package app.spaceeq.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** An app that has had an audio session, with the usage it played. */
data class SeenApp(val pkg: String, val usage: String, val lastSeen: Long)

/** Which apps get effects: media apps by default, communication apps and usages off, the user's switch wins. */
object AppPolicy {
    private val COMM_PKGS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "com.google.android.apps.messaging", "com.samsung.android.messaging",
        "com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer", "com.android.phone", "com.android.server.telecom",
        "com.google.android.apps.tachyon", "com.google.android.apps.meetings", "com.microsoft.teams", "us.zoom.videomeetings",
        "com.skype.raider", "com.samsung.android.incallui", "com.samsung.android.app.telephonyui", "org.thoughtcrime.securesms",
    )

    fun isCommUsage(usage: String?): Boolean = usage != null && (usage.contains("VOICE_COMMUNICATION") || usage.contains("NOTIFICATION") || usage.contains("ALARM") || usage.contains("ASSISTANCE_SONIFICATION") || usage.contains("ASSISTANT") || usage.contains("EMERGENCY"))
    fun isCommPackage(pkg: String) = pkg in COMM_PKGS

    fun defaultOn(pkg: String, usage: String? = null) = !isCommPackage(pkg) && !isCommUsage(usage)

    fun allowed(pkg: String, overrides: Map<String, Boolean>, usage: String? = null): Boolean = overrides[pkg] ?: defaultOn(pkg, usage)

    fun overridesToJson(m: Map<String, Boolean>) = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v) } }.toString()
    fun overridesFromJson(s: String?): Map<String, Boolean> = runCatching { val o = JSONObject(s!!); o.keys().asSequence().associateWith { o.getBoolean(it) } }.getOrDefault(emptyMap())
    fun seenToJson(m: Map<String, SeenApp>) = JSONObject().also { o -> m.values.forEach { o.put(it.pkg, JSONObject().put("u", it.usage).put("t", it.lastSeen)) } }.toString()
    fun seenFromJson(s: String?): Map<String, SeenApp> = runCatching {
        val o = JSONObject(s!!); o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { SeenApp(k, it.optString("u", "?"), it.optLong("t")) } }
    }.getOrDefault(emptyMap())
}

/** Runs [action] at once, then at most once per [ms] with whatever changed in between (leading plus trailing edge). */
class Throttle(private val scope: CoroutineScope, private val ms: Long, private val action: () -> Unit) {
    private var job: Job? = null
    private var pending = false
    @Synchronized fun poke() {
        if (job?.isActive == true) { pending = true; return }
        action()
        job = scope.launch { delay(ms); val p = synchronized(this@Throttle) { pending.also { pending = false } }; if (p) action() }
    }
}
