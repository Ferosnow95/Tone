package app.spaceeq.core

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds the shareable diagnostics zip. */
object DiagExport {
    private val LOGCAT_FILTER = "AudioFlinger|AudioPolicy|EffectsFactory|AudioEffect|EffectHAL|Effect|reverb|virtualizer|DynamicsProc|Visualizer|Dolby|SoundAlive|spaceeq|AudioTrack|AudioService"

    private fun logcatCmd(): String =
        "S=\$(date -d \"@\$(( \$(date +%s) - 600 ))\" '+%m-%d %H:%M:%S.000' 2>/dev/null); " +
            "logcat -d -v threadtime \${S:+-T \"\$S\"} 2>&1 | grep -i -E '$LOGCAT_FILTER' | tail -n 8000"

    fun deviceInfo(ctx: Context): JSONObject {
        val pm = ctx.packageManager
        val pi = runCatching { pm.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val effects = JSONArray()
        runCatching { android.media.audiofx.AudioEffect.queryEffects()?.forEach {
            effects.put(JSONObject().put("name", it.name).put("implementor", it.implementor).put("type", it.type.toString()).put("uuid", it.uuid.toString()).put("connectMode", it.connectMode))
        } }
        return JSONObject()
            .put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("device", Build.DEVICE).put("androidRelease", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT).put("incremental", Build.VERSION.INCREMENTAL)
            .put("app", "${ctx.packageName} ${pi?.versionName} (${pi?.longVersionCode})")
            .put("shizuku", Shell.state.value.name).put("route", Engine.route.value.let { "${it.cls} ${it.kind} ${it.name}" })
            .put("engineEnabled", Engine.enabled.value).put("verbose", Diag.verbose.value)
            .put("codec", Engine.output.value.codec ?: JSONObject.NULL).put("mixerRate", Engine.output.value.mixerRate ?: JSONObject.NULL)
            .put("permissions", JSONObject().apply { Perms.SELF_GRANT.forEach { put(it.substringAfterLast('.'), Perms.has(ctx, it)) } })
            .put("sessions", JSONArray(Engine.players.value.map { JSONObject().put("pkg", it.pkg).put("session", it.session ?: JSONObject.NULL).put("state", it.state.name).put("blockedBy", it.blockedBy ?: JSONObject.NULL) }))
            .put("queryEffects", effects)
    }

    suspend fun build(ctx: Context): File {
        val dir = File(ctx.cacheDir, "logs").also { it.mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("tone-diagnostics") }?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(dir, "tone-diagnostics-$stamp.zip")
        val flinger = Shell.exec("dumpsys media.audio_flinger", 30000).out
        val audio = Shell.exec("dumpsys audio", 30000).out
        val logcat = Shell.exec(logcatCmd(), 30000).out
        val chains = Engine.diagnosticsChains()
        val writes = Diag.writeRecords()
        val dpConfigs = JSONArray(); for (i in 0 until chains.length()) dpConfigs.put(JSONObject().put("session", chains.getJSONObject(i).getInt("session")).put("config", chains.getJSONObject(i).get("dynamicsProcessing")))
        val mism = writes.filter { it.mismatch }
        val summary = JSONObject().put("total", writes.size).put("mismatches", mism.size).put("mismatchList", JSONArray(mism.takeLast(200).map { it.toJson() }))
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("README.txt", "Tone diagnostics $stamp\nevents.txt: re-assert/event ring buffer\ncapture.json: capture engine state, meters, plan and fallback reasons\nsettings.json: UI values and the engine values they map to\neffects.json: per session and effect state\nwrite_log.json/txt: every parameter write with return code and readback (mismatches flagged)\ndp_config.json: DynamicsProcessing as applied\ncapabilities.json: probed parameter ranges and refused virtualizer modes\nregistry.json: every live effect and tap we hold (session, type, id, purpose, age)\nvisualizer.json: Visualizer state (enabled, capture size, last data)\nselfcheck.json: switch states and bypass vs maximum sweep\nverbose_trace.txt: per-change traces (when Verbose is on)\ndumpsys_*.txt, logcat.txt, device.json\n")
            put("events.txt", ReassertLog.export())
            put("capture.json", app.spaceeq.capture.CaptureController.diagnostics().toString(2))
            put("verbose_trace.txt", Diag.traceLines().joinToString("\n").ifEmpty { "(verbose logging was off)" })
            put("settings.json", DiagJson.settings(Engine.profiles.value, Engine.route.value.cls).toString(2))
            put("effects.json", chains.toString(2))
            put("write_log.json", JSONObject().put("summary", summary).put("writes", JSONArray(writes.map { it.toJson() })).toString(1))
            put("write_log.txt", writes.joinToString("\n") { it.line() })
            put("dp_config.json", dpConfigs.toString(2))
            put("autoeq.json", JSONObject().put("route", Engine.route.value.let { JSONObject().put("kind", it.kind).put("name", it.name).put("key", it.key) })
                .put("active", Engine.autoEq.value?.let { ProfileJson.autoEq(it.profile) } ?: JSONObject.NULL)
                .put("saved", JSONArray(Engine.autoEqSaved.value.values.map { JSONObject().put("key", it.key).put("device", it.deviceName).put("profile", it.profile.label) })).toString(2))
            put("registry.json", JSONObject().put("liveInstances", EffectRegistry.count()).put("instances", EffectRegistry.toJson()).toString(2))
            put("capabilities.json", DeviceCaps.current().toJson().toString(2))
            put("visualizer.json", Viz.state.value.let { v -> JSONObject().put("session", v.session ?: JSONObject.NULL).put("attachedTo", v.attachedTo ?: JSONObject.NULL).put("enabled", v.enabled).put("captureSize", v.captureSize)
                .put("lastDataAgoMs", if (v.lastDataAt == 0L) JSONObject.NULL else System.currentTimeMillis() - v.lastDataAt).put("lastSignalAgoMs", if (v.lastSignalAt == 0L) JSONObject.NULL else System.currentTimeMillis() - v.lastSignalAt)
                .put("recreates", v.recreates).put("usingGlobalMix", v.usingGlobal).put("error", v.error ?: JSONObject.NULL) }.toString(2))
            put("selfcheck.json", JSONObject().put("switches", Engine.profiles.value.entries.associate { it.key.name to JSONObject(ProfileJson.toJson(it.value).getJSONObject("switches").toString()).put("limiter", it.value.tone.limiter) }.let { m -> JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v) } } }).put("status", Diag.selfCheckStatus.value).put("results", JSONArray(Diag.selfCheck.value.map { it.toJson() })).toString(2))
            put("dumpsys_audio_flinger.txt", flinger)
            put("dumpsys_audio.txt", audio)
            put("logcat.txt", logcat.ifEmpty { "(empty)" })
            put("device.json", deviceInfo(ctx).toString(2))
        }
        return out
    }
}
