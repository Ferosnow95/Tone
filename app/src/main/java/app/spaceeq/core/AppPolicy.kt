package app.spaceeq.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** An app that has had an audio session, with the usage it played. */
data class SeenApp(val pkg: String, val usage: String, val lastSeen: Long)

/** The user's per-app choice. [AUTO_ALLOWED] is an app switched on before there were engines: Auto, but never off by default. */
enum class AppChoice(val label: String) { AUTO("Auto"), AUTO_ALLOWED("Auto"), CAPTURE("Capture"), SYSTEM("System"), OFF("Off") }

enum class EngineKind(val label: String) { CAPTURE("Capture"), SYSTEM("System effects"), OFF("Off") }

/** Which apps get effects and from which engine: media apps by default, communication apps and usages off, the user's choice wins. */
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

    /** Apps that Auto sends to the capture engine. */
    val MUSIC_PKGS = setOf(
        "com.spotify.music", "com.google.android.apps.youtube.music", "com.aspiro.tidal", "com.apple.android.music", "deezer.android.app",
        "com.amazon.mp3", "com.qobuz.music", "com.soundcloud.android", "com.maxmpz.audioplayer", "com.sec.android.app.music",
    )

    fun engineFor(pkg: String, choices: Map<String, AppChoice>, usage: String? = null): EngineKind = when (choices[pkg] ?: AppChoice.AUTO) {
        AppChoice.OFF -> EngineKind.OFF
        AppChoice.CAPTURE -> EngineKind.CAPTURE
        AppChoice.SYSTEM -> EngineKind.SYSTEM
        AppChoice.AUTO_ALLOWED -> if (pkg in MUSIC_PKGS) EngineKind.CAPTURE else EngineKind.SYSTEM
        AppChoice.AUTO -> when { pkg in MUSIC_PKGS -> EngineKind.CAPTURE; defaultOn(pkg, usage) -> EngineKind.SYSTEM; else -> EngineKind.OFF }
    }

    fun allowed(pkg: String, choices: Map<String, AppChoice>, usage: String? = null): Boolean = engineFor(pkg, choices, usage) != EngineKind.OFF

    fun overridesToJson(m: Map<String, AppChoice>) = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v.name) } }.toString()
    /** Also reads the on/off booleans written up to 0.2.5. */
    fun overridesFromJson(s: String?): Map<String, AppChoice> = runCatching {
        val o = JSONObject(s!!)
        o.keys().asSequence().mapNotNull { k ->
            val c = when (val v = o.get(k)) {
                is Boolean -> if (v) AppChoice.AUTO_ALLOWED else AppChoice.OFF
                else -> AppChoice.entries.firstOrNull { it.name == v.toString() }
            }
            c?.let { k to it }
        }.toMap()
    }.getOrDefault(emptyMap())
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
