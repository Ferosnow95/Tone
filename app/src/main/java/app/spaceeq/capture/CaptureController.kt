package app.spaceeq.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import app.spaceeq.MainActivity
import app.spaceeq.R
import app.spaceeq.core.AppPolicy
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.FxRepo
import app.spaceeq.core.FxStatus
import app.spaceeq.core.SafetyMode
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.ReassertLog
import app.spaceeq.core.ReverbFallback
import app.spaceeq.core.ReverbSupport
import app.spaceeq.core.RoomPreset
import app.spaceeq.core.SessionChain
import app.spaceeq.core.Shell
import app.spaceeq.core.ShizukuState
import app.spaceeq.core.Viz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

data class CaptureState(
    /** Audio is flowing through the capture engine. */
    val running: Boolean = false,
    /** Apps sent back to system effects for their current playback, with the reason. */
    val fallbacks: Map<String, String> = emptyMap(),
    val note: String? = null,
)

/**
 * Decides which apps the capture engine owns and when it runs. Everything happens on one thread, in the order
 * that keeps an app from ever being processed twice: stop capture, move ownership, start capture.
 */
object CaptureController {
    private const val TICK_MS = 250L
    /** A fallback to system effects ends once the app has been quiet this long. */
    private const val QUIET_MS = 3000L
    private const val ALERT_CHANNEL = "tone_alerts"
    private const val ALERT_ID = 2
    private const val DOSE_ID = 3
    private var doseAt = 0L

    val state = MutableStateFlow(CaptureState())
    val meters = MutableStateFlow<MeterSnapshot?>(null)

    private val dispatcher by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "tone-capture-ctl") }.asCoroutineDispatcher() }
    private var scope: CoroutineScope? = null
    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private lateinit var app: Context

    private var client: CaptureClient? = null
    private var engine: CaptureEngine? = null
    private var chain: SessionChain? = null
    private var sessionId = 0
    private var runningUids: Set<Int> = emptySet()
    private var plan: CapturePlan? = null
    /** The native reverb preset the engine was last given. */
    private var applied: Int? = null
    private val meterMath = MeterMath()
    @Volatile private var meterReset = false
    @Volatile private var compare = false
    private var chainBypassed = false
    @Volatile private var chainTrouble = false
    @Volatile private var helperDied = false

    /** Capture apps (package to uid), refreshed when the choices change. */
    private var apps: Map<String, Int> = emptyMap()
    private var appsKey: Any? = null
    private var appsAt = 0L
    private val lastPlaying = HashMap<Int, Long>()
    private val playingSince = HashMap<Int, Long>()
    /** uid to reason; cleared once the app has been quiet for a while. */
    private val fallback = HashMap<Int, String>()
    private var shizukuWasReady = false
    private var chainCheckedAt = 0L
    private var polledAt = 0L

    fun start(ctx: Context) {
        if (loop?.isActive == true) return
        app = ctx.applicationContext
        FxRepo.init(app)
        runCatching { app.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver) }
        val s = CoroutineScope(SupervisorJob() + dispatcher)
        scope = s
        s.launch {
            merge(Engine.enabled.map { }, Engine.appOverrides.map { }, Engine.profile.map { }, Engine.autoEq.map { }, Engine.ddc.map { },
                Engine.route.map { }, Engine.playingUids.map { }, Shell.state.map { }, FxRepo.changes.map { }).collect { wake.trySend(Unit) }
        }
        if (Build.VERSION.SDK_INT >= 31) runCatching { am().addOnModeChangedListener(app.mainExecutor, modeListener) }
        loop = s.launch {
            while (true) {
                runCatching { tick() }.onFailure {
                    ReassertLog.add("capture", null, null, "capture failed", it.toString())
                    runCatching { stopCapture("error: ${it.message}") }
                    runCatching { Engine.claim(emptySet(), emptySet()) }
                    delay(2000)
                }
                val busy = engine != null || Engine.playingUids.value.isNotEmpty() || fallback.isNotEmpty()
                if (busy) withTimeoutOrNull(if (engine != null && Viz.uiVisible) 50L else TICK_MS) { wake.receive() } else wake.receive()
                delay(20)
            }
        }
    }

    /** Blocks until capture is released; called when the service goes away. */
    fun shutdown() {
        val s = scope ?: return
        scope = null
        runCatching { app.contentResolver.unregisterContentObserver(volumeObserver) }
        if (Build.VERSION.SDK_INT >= 31) runCatching { am().removeOnModeChangedListener(modeListener) }
        runCatching {
            runBlocking {
                withTimeoutOrNull(3000) {
                    val j = CoroutineScope(dispatcher).launch {
                        loop?.cancel()
                        stopCapture("service stopped")
                        client?.unbind(); client = null
                        Engine.claim(emptySet(), emptySet())
                    }
                    j.join()
                }
            }
        }
        s.cancel()
        loop = null
    }

    private val volumeObserver by lazy {
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { wake.trySend(Unit) }
        }
    }

    private val modeListener by lazy { AudioManager.OnModeChangedListener { wake.trySend(Unit) } }
    private fun am() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun setCompare(on: Boolean) { compare = on; wake.trySend(Unit) }

    fun resetMeters() { meterReset = true }

    private fun refreshApps(now: Long) {
        val choices = Engine.appOverrides.value
        if (appsKey === choices && now - appsAt < 30_000) return
        appsKey = choices; appsAt = now
        val pm = app.packageManager
        apps = (AppPolicy.MUSIC_PKGS + choices.keys)
            .filter { it != app.packageName && AppPolicy.engineFor(it, choices) == EngineKind.CAPTURE }
            .mapNotNull { p -> runCatching { p to pm.getPackageUid(p, 0) }.getOrNull() }.toMap()
    }

    private suspend fun tick() {
        val now = SystemClock.uptimeMillis()
        refreshApps(now)
        val shizuku = Shell.state.value
        if (shizuku == ShizukuState.READY) {
            if (!shizukuWasReady) app.getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
            shizukuWasReady = true
        } else if (shizukuWasReady && shizuku == ShizukuState.NOT_RUNNING) {
            shizukuWasReady = false
            if (apps.isNotEmpty()) { ReassertLog.add("capture", null, null, "Shizuku stopped; using system effects"); alert() }
        }

        val playing = Engine.playingUids.value
        for (uid in apps.values) {
            if (uid in playing) { lastPlaying[uid] = now; playingSince.getOrPut(uid) { now } }
            else if (now - (lastPlaying[uid] ?: 0L) > 1000) playingSince.remove(uid)
            if (uid in fallback && now - (lastPlaying[uid] ?: 0L) > QUIET_MS) fallback.remove(uid)
        }

        val eligible = Engine.enabled.value && shizuku == ShizukuState.READY
        if (!eligible) fallback.clear()
        val owned = if (eligible) apps.filterValues { it !in fallback } else emptyMap()
        val uids = owned.values.toSet()
        val call = am().mode != AudioManager.MODE_NORMAL

        val e = engine
        e?.checkOutput()
        if (e != null) {
            val active = uids.filter { it in playing }
            val verdict = CaptureRules.verdict(CaptureRules.Run(now, e.startedAt, e.lastBlockAt, e.lastSignalAt, Engine.playingSeenAt,
                active.map { playingSince[it] ?: now }, uids.mapNotNull { lastPlaying[it] }.maxOrNull()))
            val why = when {
                !eligible -> if (shizuku != ShizukuState.READY) "Shizuku is not ready" else "Tone is off"
                call -> "call or ringtone"
                runningUids != uids -> "app list changed"
                helperDied -> "capture helper stopped".also { fail(active, it) }
                e.failed != null -> e.failed!!.also { fail(active.ifEmpty { uids.toList() }, it) }
                verdict == CaptureRules.Verdict.STALL -> "no audio from the capture pipe".also { fail(active, it) }
                verdict == CaptureRules.Verdict.SILENT -> "captured only digital silence while playing".also { fail(active, it) }
                verdict == CaptureRules.Verdict.IDLE -> "idle"
                else -> null
            }
            if (why != null) { stopCapture(why); wake.trySend(Unit) }
        }

        // ownership: capture is stopped above before any app is handed back, and moved here before it starts
        val still = if (eligible) apps.filterValues { it !in fallback } else emptyMap()
        Engine.claim(still.keys, still.values.toSet())

        if (engine == null && !call && eligible) {
            val heard = still.filterValues { it in playing }
            if (heard.keys.any { CaptureRules.stillPlaying(Engine.sessionClosedAt(it), Engine.playingSeenAt) }) startCapture(still.values.toSet())
            // a session just closed: read the playback state again before believing it is still playing
            else if (heard.isNotEmpty()) Engine.requestPoll()
        }
        engine?.let {
            // who is playing comes from the dump, which is only read on request once callbacks go quiet
            if (now - polledAt > 1000) { polledAt = now; Engine.requestPoll() }
            run(it, now)
        }

        publish()
    }

    /** Lets an app that fell back to system effects try capture again straight away. */
    fun retry(pkg: String) {
        scope?.launch { apps[pkg]?.let { fallback.remove(it) }; wake.send(Unit) }
    }

    private fun fail(uids: List<Int>, reason: String, detail: String = "") {
        for (uid in uids) {
            fallback[uid] = reason
            val pkg = apps.entries.firstOrNull { it.value == uid }?.key ?: "uid:$uid"
            ReassertLog.add("capture", null, pkg, "back to system effects for this playback", if (detail.isEmpty()) reason else "$reason\n$detail")
        }
    }

    private fun startCapture(uids: Set<Int>) {
        helperDied = false
        val c = client ?: CaptureClient(app) { helperDied = true; wake.trySend(Unit) }.also { client = it }
        if (sessionId == 0) sessionId = am().generateAudioSessionId()
        val p = currentPlan()
        val e = CaptureEngine(app, sessionId)
        try {
            e.prepare(p)
            val source = c.start(uids.toIntArray())
            if (source == null) { e.close(); fail(uids.filter { it in Engine.playingUids.value }, c.lastError, c.lastDetail); wake.trySend(Unit); return }
            e.start(source)
        } catch (t: Throwable) {
            c.stop(); e.close()
            fail(uids.filter { it in Engine.playingUids.value }, "capture could not start: ${t.message}")
            wake.trySend(Unit)
            return
        }
        engine = e; runningUids = uids; plan = null; applied = null
        meterMath.reset()
        Engine.captureLive = true; Engine.captureSession = sessionId
        ReassertLog.add("capture", sessionId, null, "capture started", "${c.helper}; " + apps.filterValues { it in uids }.keys.joinToString())
        Engine.requestPoll()
    }

    private fun stopCapture(why: String) {
        val e = engine ?: return
        engine = null; runningUids = emptySet(); plan = null
        client?.stop()          // unregisters the policy: the apps are audible again from here
        e.close()
        chain?.release(); chain = null
        val seconds = (SystemClock.uptimeMillis() - e.startedAt) / 1000.0
        FxRepo.saveDose()
        FxStatus.clear()
        doseAt = 0
        val stats = String.format(Locale.US, "ran %.1f s, underruns %d, missed blocks %d, max limiter reduction %.1f dB",
            seconds, e.underruns, e.missedBlocks, abs(e.maxReductionDb))
        Engine.captureLive = false; Engine.captureSession = null
        meters.value = null
        ReassertLog.add("capture", sessionId, null, "capture stopped", "$why; $stats")
        Engine.requestPoll()
    }

    private fun currentPlan(): CapturePlan {
        val p = Engine.profile.value
        val r = Engine.route.value
        val env = FxEnv(
            autoEq = Engine.autoEq.value?.profile, ddc = Engine.ddc.value, hearing = FxRepo.hearingFor(r.key),
            scripts = p.fx.liveProg.slots().values.mapNotNull { id -> FxRepo.scriptText(id)?.let { id to it } }.toMap(), speaker = r.cls == DeviceClass.SPEAKER,
        )
        return CapturePlan.build(p, Engine.plan(), env)
    }

    /** Volume for the effects that depend on it, and the listening log. */
    private fun volumeAndDose(e: CaptureEngine, p: CapturePlan, now: Long) {
        if (p.fx.loudness == null && p.fx.safety == null) { doseAt = 0; return }
        val a = am()
        val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = a.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        val device = when (Engine.route.value.kind) {
            "Bluetooth" -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            "Wired" -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            else -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
        val db = runCatching { a.getStreamVolumeDb(AudioManager.STREAM_MUSIC, cur, device) }.getOrDefault(Float.NaN)
        val (loud, safe) = VolumeMath.attenuation(cur, max, db)
        e.setVolume(loud, safe)

        val safety = p.fx.safety ?: run { doseAt = 0; return }
        if (doseAt == 0L) { doseAt = now; return }
        val dt = (now - doseAt) / 1000.0
        if (dt < 1.0) return
        doseAt = now
        val (dba, reduction) = e.safetyLevel()
        val heard = !safety.paused && now - e.lastSignalAt < 1000
        val snap = FxRepo.record(if (heard) dt else 0.0, dba, reduction)
        if (Engine.profile.value.fx.earSafety.mode != SafetyMode.MONITOR) FxRepo.reminder(snap)?.let { remind(it) }
    }

    private fun remind(percent: Int) = notify(DOSE_ID, "Listening reminder", "About $percent % of the weekly sound allowance used (estimate).")

    /** Parameters, output-session effects and meters while capture runs. */
    private suspend fun run(e: CaptureEngine, now: Long) {
        val next = currentPlan()
        val changed = next.copy(session = null) != plan?.copy(session = null, nativeReverb = null)
        if (changed) e.apply(next.copy(nativeReverb = applied))
        e.compare = compare
        volumeAndDose(e, next, now)

        val wanted = next.session
        if (wanted == null) { chain?.release(); chain = null }
        else {
            val fresh = chain == null
            val c = chain ?: SessionChain(sessionId, app.packageName, android.os.Process.myPid()).also {
                it.onTrouble = { _, _ -> chainTrouble = true; wake.trySend(Unit) }
                // a refusal on Tone's own output says nothing about the apps' sessions
                it.marksSupport = false
                chain = it
                chainCheckedAt = now
            }
            val check = now - chainCheckedAt > 3000
            val repair = !fresh && (check || chainTrouble) && now - chainCheckedAt > 300
            if (repair) chainCheckedAt = now
            // creation is only retried on the check interval, so an effect that cannot be made is not hammered
            if (fresh) Engine.trimIdleChains()
            val made = ArrayList<String>()
            if (fresh || repair) {
                made += c.ensure()
                if (c.failed.isNotEmpty() && Engine.releaseIdleChains("released all idle chains: a capture output effect could not be created") > 0) made += c.ensure()
                for (s in c.failed) if (c.failLogged.add("${s.name}|${s.error}")) ReassertLog.add("fx fail", sessionId, c.pkg, "could not create ${s.name} on the capture output", s.error ?: "")
                if (made.isNotEmpty()) ReassertLog.add("capture", sessionId, null, "effects on the capture output session", made.joinToString())
            }
            val broken = repair && c.unhealthy().isNotEmpty()
            if (repair) chainTrouble = false
            if (made.isNotEmpty() || broken || plan?.session == null || !samePush(wanted, plan?.session) || compare != chainBypassed) {
                c.push(wanted, bypass = compare, force = made.isNotEmpty() || broken || compare != chainBypassed)
                chainBypassed = compare
            }
        }
        // no Android reverb would attach to the output session: the native engine supplies the nearest one
        val rv = wanted?.reverb
        val native = if (rv != null && chain?.let { it.reverb.fx == null && (ReverbSupport.unavailable.value || it.reverb.error != null) } == true)
            ReverbFallback.nativePreset(rv.decayMs, Engine.profile.value.space.room == RoomPreset.PLATE) else null
        if (native != applied) { applied = native; e.apply(next.copy(nativeReverb = native)); plan = next.copy(nativeReverb = native) }
        else plan = next.copy(nativeReverb = native)

        if (meterReset) { meterReset = false; meterMath.reset() }
        val i = FloatArray(2); val pre = FloatArray(2); val out = FloatArray(2)
        e.takePeaks(i, pre, out)
        meters.value = meterMath.update(now, i, pre, out, e.reductionDb, e.underruns)
    }

    private fun samePush(a: app.spaceeq.core.EffectPlan, b: app.spaceeq.core.EffectPlan?) =
        b != null && a.reverb == b.reverb && a.virt == b.virt && a.mbc == b.mbc && a.limiterCfg == b.limiterCfg

    private fun publish() {
        val names = fallback.entries.mapNotNull { (uid, why) -> apps.entries.firstOrNull { it.value == uid }?.key?.let { it to why } }.toMap()
        state.value = CaptureState(engine != null, names, engine?.convolverError)
    }

    private fun alert() = notify(ALERT_ID, "Shizuku needs restarting", "Capture is paused and apps use system effects until Shizuku runs again.")

    private fun notify(id: Int, title: String, text: String) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Tone alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(app, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        runCatching { nm.notify(id, n) }
    }

    /** Snapshot for the diagnostics zip. */
    suspend fun diagnostics(): JSONObject {
        val build: () -> JSONObject = {
            val o = JSONObject()
                .put("running", engine != null).put("session", sessionId).put("shizuku", Shell.state.value.name)
                .put("captureApps", JSONObject(apps as Map<*, *>)).put("runningUids", JSONArray(runningUids.toList()))
                .put("owned", JSONArray(Engine.captured.value.toList())).put("playingUids", JSONArray(Engine.playingUids.value.toList()))
                .put("fallbacks", JSONObject().also { f -> fallback.forEach { (k, v) -> f.put(k.toString(), v) } })
                .put("helperError", client?.lastError ?: "").put("helperDetail", client?.lastDetail ?: "")
            engine?.let { o.put("missedBlocks", it.missedBlocks).put("underruns", it.underruns).put("convolverError", it.convolverError ?: JSONObject.NULL) }
            meters.value?.let { m ->
                o.put("meters", JSONObject().put("inputDb", JSONArray(m.input)).put("beforeLimiterDb", JSONArray(m.beforeLimiter)).put("outputDb", JSONArray(m.output))
                    .put("holdDb", JSONArray(m.hold)).put("reductionDb", m.reductionDb.toDouble()).put("excessDb", m.excessDb.toDouble()).put("underruns", m.underruns))
            }
            val p = currentPlan()
            o.put("plan", JSONObject().put("graphicEq", p.graphicEq ?: JSONObject.NULL).put("gainLeftDb", p.gainLeftDb.toDouble()).put("gainRightDb", p.gainRightDb.toDouble())
                .put("postGainDb", p.postGainDb.toDouble()).put("limiterThresholdDb", p.limiterThresholdDb.toDouble()).put("limiterReleaseMs", p.limiterReleaseMs.toDouble()).put("truePeak", p.truePeak)
                .put("crossfeedMode", p.crossfeedMode ?: JSONObject.NULL).put("widen", p.widen ?: JSONObject.NULL).put("convolver", p.convolverFile ?: JSONObject.NULL)
                .put("fx", "filters=${p.fx.left.size}/${p.fx.right.size} ddc=${p.fx.ddc != null} compander=${p.fx.compander != null} tube=${p.fx.tube} " +
                    "virtualBass=${p.fx.virtualBass != null} loudness=${p.fx.loudness != null} hearing=${p.fx.hearing} earSafety=${p.fx.safety != null} " +
                    "scripts=${p.fx.scripts.entries.joinToString { "${it.key}:${it.value.id}" }} reverbPreset=${p.fx.reverbPreset} irMode=${p.fx.irMode} irNormalise=${p.fx.irNormalise}")
                .put("fxStatus", JSONObject(FxStatus.flow.value.entries.associate { it.key.name to it.value.toString() } as Map<*, *>))
                .put("scriptStatus", JSONObject(FxStatus.scripts.value.entries.associate { it.key to it.value.toString() } as Map<*, *>))
                .put("sessionEffects", p.session?.let { s -> "reverb=${s.reverb != null} virtualizer=${s.virt != null} dynamics=${s.mbc.on}" } ?: "none"))
            chain?.let { o.put("sessionChain", it.describe()) }
            o
        }
        val s = scope ?: return build()
        var result = JSONObject()
        val j = s.launch { result = build() }
        j.join()
        return result
    }
}
