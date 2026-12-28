package app.spaceeq.core

import kotlinx.coroutines.Job
import android.os.SystemClock
import android.content.Context
import app.spaceeq.capture.CaptureController
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

enum class PlayerState { PROCESSED, WAITING, BLOCKED, OFF }

data class PlayerRow(val pkg: String, val label: String, val session: Int?, val sampleRate: Int?, val state: PlayerState, val blockedBy: String? = null, val engine: EngineKind = EngineKind.SYSTEM)
data class Conflict(val holderPkg: String, val holderPid: Int, val effect: String, val session: Int, val targetPkg: String)
data class OutputInfo(val route: RouteInfo, val mixerRate: Int?, val codec: String?)
data class SamsungInfo(val dolby: Boolean?, val soundAliveActive: Boolean?, val dolbyProfile: Int?) {
    /** The line about Samsung's own processing, or null on a device that shows no trace of it. */
    fun line(): String? {
        if (dolby == null && soundAliveActive != true) return null
        return listOfNotNull(
            dolby?.let { if (it) "Dolby Atmos on" else "Dolby Atmos off" },
            soundAliveActive?.let { if (it) "SoundAlive active" else "SoundAlive idle" },
        ).joinToString(" · ")
    }
}

private data class Player(val pkg: String, val uid: Int, val session: Int?, val usageOk: Boolean, val fp: Fingerprint?, val usage: String = "?")

/** Discovery, effect chains, re-assert logic and live status for the whole app. */
object Engine {
    const val GRACE_MS = 15_000L
    const val NEW_SESSION_DEBOUNCE_MS = 700L   // only used for route-settle re-assert
    const val MEDIA_HOLD_MS = 3 * 60_000L
    private val RECHECK_MS = longArrayOf(150, 400, 900, 1800)
    private const val FAST_RETRY_MS = 50L
    private const val FAST_RETRY_WINDOW_MS = 2_000L
    const val COALESCE_MS = 100L
    private const val WATCHDOG_MS = 3_000L
    const val MIN_INTERNAL_MS = 300L
    /** Reasons that never re-push unchanged parameters to a live effect. */
    private val SOFT_REASONS = setOf("settings changed", "playback config changed", "OPEN broadcast", "session active again", "create retry")
    private val INTERNAL = listOf("enable lost", "control lost", "watchdog", "not enabled (self)")

    private lateinit var app: Context
    lateinit var prefs: Prefs; private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val main = Handler(Looper.getMainLooper())
    private val myPid = android.os.Process.myPid()
    private val myUid = android.os.Process.myUid()
    private var started = false

    val enabled = MutableStateFlow(true)
    val profiles = MutableStateFlow<Map<DeviceClass, Profile>>(emptyMap())
    val route = MutableStateFlow(RouteInfo.UNKNOWN)
    val players = MutableStateFlow<List<PlayerRow>>(emptyList())
    val conflicts = MutableStateFlow<List<Conflict>>(emptyList())
    val output = MutableStateFlow(OutputInfo(RouteInfo.UNKNOWN, null, null))
    val samsung = MutableStateFlow(SamsungInfo(null, null, null))
    val playing = MutableStateFlow(false)
    val currentApp = MutableStateFlow<String?>(null)
    val chainActive = MutableStateFlow(false)
    val caps = MutableStateFlow(DeviceCaps.DEFAULT)
    /** AutoEq profiles saved per output, and the one for the current output (null on speakers or when none is saved). */
    val autoEqSaved = MutableStateFlow<Map<String, AutoEqAssign>>(emptyMap())
    val autoEq = MutableStateFlow<AutoEqAssign?>(null)
    lateinit var autoEqRepo: AutoEqRepo; private set
    lateinit var ddcRepo: DdcRepo; private set
    val ddcSaved = MutableStateFlow<Map<String, DdcAssign>>(emptyMap())
    /** The DDC in effect: the one saved for this headphone output, else the one in the profile. */
    val ddc = MutableStateFlow<DdcData?>(null)

    val profile: StateFlow<Profile> get() = activeProfile
    private val activeProfile = MutableStateFlow(Profile())

    private val chains = LinkedHashMap<Int, SessionChain>()
    /** Package to when it last closed an audio session (uptime). */
    private val closedSessions = ConcurrentHashMap<String, Long>()
    fun sessionClosedAt(pkg: String): Long? = closedSessions[pkg]
    /** When the dump behind [playingUids] was read (uptime). */
    @Volatile var playingSeenAt = 0L; private set
    private val firstSeen = HashMap<Int, Long>()
    private val holders = ConcurrentHashMap<Int, Conflict>()
    private val broadcastSessions = ConcurrentHashMap<Int, String>()
    @Volatile private var lastAf: AfDump? = null
    @Volatile private var lastAfAt = 0L
    @Volatile private var lastAfText = ""
    @Volatile private var lastCodec: String? = null
    private var pollCount = 0

    private val pollSignal = Channel<Unit>(Channel.CONFLATED)
    private val reassertSignal = Channel<Unit>(Channel.CONFLATED)
    private val pending = ConcurrentHashMap<Int, MutableSet<String>>()   // session (-1 = all) -> reasons

    val ui = MutableStateFlow(UiSettings())
    fun setUi(f: (UiSettings) -> UiSettings) { val n = f(ui.value); ui.value = n; prefs.uiSettings = n.toJson() }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = Prefs(app)
        ui.value = UiSettings.fromJson(prefs.uiSettings)
        appOverrides.value = AppPolicy.overridesFromJson(prefs.appOverrides); seenApps.value = AppPolicy.seenFromJson(prefs.appsSeen)
        autoEqRepo = AutoEqRepo(app); ddcRepo = DdcRepo(app)
        ddcSaved.value = DdcStore.fromJson(prefs.ddcDevices)
        autoEqSaved.value = AutoEqStore.fromJson(prefs.autoEq)
        enabled.value = prefs.enabled
        Diag.verbose.value = prefs.verbose; Viz.forceFast = prefs.verbose
        profiles.value = prefs.loadProfiles()
        route.value = Route.current(app)
        DeviceCaps.active = prefs.caps?.let { runCatching { DeviceCaps.fromJson(org.json.JSONObject(it)) }.getOrNull() }
            ?.takeIf { it.probed && it.fingerprint == android.os.Build.FINGERPRINT }
        caps.value = DeviceCaps.current()
        VirtSupport.load(prefs.virtRefused); VirtSupport.persist = { prefs.virtRefused = it }
        ReverbSupport.unavailable.value = prefs.reverbMissing == android.os.Build.FINGERPRINT
        ReverbSupport.persist = { prefs.reverbMissing = if (it) android.os.Build.FINGERPRINT else null }
        recomputeActive()
    }

    private fun recomputeActive() {
        activeProfile.value = profiles.value[route.value.cls] ?: Profile()
        autoEq.value = AutoEqStore.lookup(autoEqSaved.value, route.value)
        ddc.value = DdcStore.lookup(ddcSaved.value, route.value)?.data ?: activeProfile.value.tone.ddc
    }
    internal fun plan() = EffectPlan.build(activeProfile.value, DeviceCaps.current(), route.value.cls, route.value.kind, autoEq.value?.profile, ddc.value)

    // ------------------------------------------------------------ AutoEq, DDC, styles

    private fun saveAutoEq() { prefs.autoEq = AutoEqStore.toJson(autoEqSaved.value) }

    /** Saves [p] for the output [key]/[name] (null forgets it). It only takes effect while that output is the active one. */
    fun assignAutoEq(p: AutoEqProfile?, key: String, name: String) {
        var m = autoEqSaved.value
        m = if (p == null) m - key else m + (key to AutoEqAssign(key, name, p))
        autoEqSaved.value = m; saveAutoEq(); recomputeActive()
        ReassertLog.add("autoeq", null, null, if (p == null) "AutoEQ cleared for $name" else "AutoEQ ${p.label} assigned to $name",
            p?.let { "preamp ${"%.1f".format(it.preampDb)} dB, ${it.filters.count { f -> f.enabled }} filters, source ${it.source}" } ?: "")
        requestReassert(null, "autoeq changed")
    }

    /** Clears whatever profile applies to the current output. */
    fun setAutoEq(p: AutoEqProfile?) {
        val r = route.value
        if (p == null) { (AutoEqStore.lookup(autoEqSaved.value, r)?.key ?: r.key).let { assignAutoEq(null, it, r.name) }; return }
        if (r.cls == DeviceClass.HEADPHONES) assignAutoEq(p, r.key, r.name)
    }

    fun editAutoEq(key: String, f: (AutoEqProfile) -> AutoEqProfile) {
        val cur = autoEqSaved.value[key] ?: return
        val next = f(cur.profile)
        if (next == cur.profile) return
        autoEqSaved.value = autoEqSaved.value + (key to cur.copy(profile = next))
        recomputeActive()
        editedKey = key
        editCommit.poke()
    }

    @Volatile private var editedKey: String? = null
    private var lastEditLogAt = 0L
    /** Storage, effect writes and the log line run at most every 150 ms while a slider moves; the UI follows every step. */
    private val editCommit = Throttle(scope, 150) {
        saveAutoEq()
        val now = System.currentTimeMillis()
        editedKey?.let { k -> autoEqSaved.value[k]?.let { d ->
            if (now - lastEditLogAt > 1500) { lastEditLogAt = now; ReassertLog.add("autoeq", null, null, "AutoEQ edited (${d.deviceName})", "preamp ${"%.1f".format(d.profile.preampDb)} dB, ${d.profile.filters.size} filters") }
        } }
        requestReassert(null, "autoeq edited")
    }

    /** Outputs a profile can be assigned to: the current headphones, connected outputs, saved devices and paired Bluetooth devices. */
    fun deviceChoices(): List<DeviceChoice> {
        val out = LinkedHashMap<String, DeviceChoice>()
        fun add(c: DeviceChoice) { if (out.values.none { it.key == c.key || it.name.equals(c.name, true) }) out[c.key] = c }
        route.value.takeIf { it.cls == DeviceClass.HEADPHONES }?.let { add(DeviceChoice(it.key, it.name, "Connected now")) }
        runCatching {
            for (d in am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                val kind = when (d.type) { AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> "Wired"; else -> null } ?: continue
                val n = d.productName?.toString()?.ifBlank { null } ?: kind
                add(DeviceChoice(RouteInfo(DeviceClass.HEADPHONES, kind, n, d.address).key, n, "Connected"))
            }
        }
        for (a in autoEqSaved.value.values) add(DeviceChoice(a.key, a.deviceName, "Saved"))
        for (a in ddcSaved.value.values) add(DeviceChoice(a.key, a.deviceName, "Saved"))
        for (b in pairedBluetooth()) add(DeviceChoice("Bluetooth:${b.second}", b.first, "Paired"))
        return out.values.toList()
    }

    fun hasBluetoothPermission() = android.os.Build.VERSION.SDK_INT < 31 || app.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    @android.annotation.SuppressLint("MissingPermission")
    private fun pairedBluetooth(): List<Pair<String, String>> = runCatching {
        if (!hasBluetoothPermission()) return emptyList()
        val bm = app.getSystemService(android.bluetooth.BluetoothManager::class.java)
        bm?.adapter?.bondedDevices?.mapNotNull { d -> d.name?.let { it to d.address } } ?: emptyList()
    }.getOrDefault(emptyList())

    /** A manually typed headphone name; matched against the connected output's name. */
    fun manualChoice(name: String) = DeviceChoice("Manual:${name.trim().lowercase()}", name.trim(), "Typed name")

    /** Keeps a DDC for the current headphone output (restored when it reconnects), or in the profile on other outputs. */
    fun setDdc(d: DdcData) {
        val r = route.value
        if (r.cls == DeviceClass.HEADPHONES) {
            ddcSaved.value = ddcSaved.value + (r.key to DdcAssign(r.key, r.name, d)); prefs.ddcDevices = DdcStore.toJson(ddcSaved.value)
            updateProfile { p -> p.copy(switches = p.switches.copy(ddc = true, tone = true)) }
        } else updateProfile { p -> p.copy(tone = p.tone.copy(ddc = d), switches = p.switches.copy(ddc = true, tone = true)) }
        recomputeActive(); requestReassert(null, "ddc changed")
        ReassertLog.add("ddc", null, null, "DDC ${d.name} for ${r.name}", "${d.sections} sections at ${d.sampleRate} Hz, peak ${"%.1f".format(d.gains.max())} dB, preamp ${"%.1f".format(d.preampDb)} dB")
    }

    /** Parses a .vdc file and applies it. */
    fun importDdc(name: String, text: String): Result<DdcData> {
        val d = DdcParser.parse(name.removeSuffix(".vdc"), text) ?: return Result.failure(IllegalArgumentException("Not a usable .vdc file (no biquad sections found)"))
        setDdc(d); return Result.success(d)
    }

    /** Drops the DDC saved for one output, from the list in Settings. */
    fun forgetDdc(key: String) {
        ddcSaved.value = ddcSaved.value - key; prefs.ddcDevices = DdcStore.toJson(ddcSaved.value)
        recomputeActive(); requestReassert(null, "ddc changed")
    }

    fun clearDdc() {
        val r = route.value
        DdcStore.lookup(ddcSaved.value, r)?.let { ddcSaved.value = ddcSaved.value - it.key; prefs.ddcDevices = DdcStore.toJson(ddcSaved.value) }
        updateProfile { it.copy(tone = it.tone.copy(ddc = null)) }
        recomputeActive(); ReassertLog.add("ddc", null, null, "DDC cleared for ${r.name}")
    }

    fun applyStyle(st: EffectStyle) {
        updateProfile { st.apply(it).copy(style = st.id) }
        ReassertLog.add("style", null, null, "style ${st.label} (${route.value.cls.label.lowercase()})")
    }

    // ------------------------------------------------------------ public control

    fun setEnabled(on: Boolean) {
        if (enabled.value == on) return
        enabled.value = on; prefs.enabled = on
        if (on) { requestPoll(); } else scope.launch { lock.withLock { releaseAll("turned off") } }
    }

    @Volatile var selfChecking = false
    /** True while the A/B button is held: chains are bypassed and nothing re-asserts them. */
    @Volatile var comparing = false; private set

    fun setCompare(on: Boolean) {
        if (comparing == on) return
        comparing = on
        CaptureController.setCompare(on)
        scope.launch { lock.withLock { val pl = plan(); for (c in chains.values) c.push(pl, bypass = comparing, force = true) } }
    }

    // ------------------------------------------------------------ apps owned by the capture engine

    /** Packages the capture engine owns right now: no effect chain may exist for them. */
    val captured = MutableStateFlow<Set<String>>(emptySet())
    @Volatile private var capturedUids: Set<Int> = emptySet()
    /** Uids actively playing media, from the last poll. */
    val playingUids = MutableStateFlow<Set<Int>>(emptySet())
    /** True while audio of the owned apps is being captured. */
    @Volatile var captureLive = false
    /** Audio session of the capture output, for the visualizer. */
    @Volatile var captureSession: Int? = null

    private fun isCaptured(uid: Int, pkg: String) = pkg in captured.value || uid in capturedUids

    /** Hands [pkgs] to the capture engine and releases their chains; apps no longer listed are attached again. */
    suspend fun claim(pkgs: Set<String>, uids: Set<Int>) {
        lock.withLock {
            if (pkgs == captured.value && uids == capturedUids) return
            captured.value = pkgs; capturedUids = uids
            for (c in chains.values.toList()) if (c.pkg in pkgs) {
                c.release(); chains.remove(c.session); holders.remove(c.session)
                ReassertLog.add("release", c.session, c.pkg, "moved to the capture engine")
            }
            chainActive.value = chains.values.any { it.anyCreated }
        }
        requestPoll()
    }

    /** Per-effect and master switches; one log line per toggle. */
    fun setToggle(t: Toggle, on: Boolean) {
        val cls = route.value.cls
        if ((profiles.value[cls] ?: Profile()).isOn(t) == on) return
        updateProfile { it.with(t, on) }
        ReassertLog.add("toggle", null, null, "${t.label} ${if (on) "on" else "off"} (${cls.label.lowercase()})")
    }

    fun endGesture() = Diag.endGesture()

    /** Forgets the cached capability probe; the next chain creation probes again. */
    fun reprobe() { DeviceCaps.active = null; prefs.caps = null; VirtSupport.clear(); ReverbSupport.clear(); caps.value = DeviceCaps.DEFAULT; reattach() }

    /** Probes once, after the first successful reverb create (the probe needs a live reverb). */
    private fun probeCaps(chain: SessionChain) {
        if (DeviceCaps.active?.probed == true || chain.reverb.fx == null || chain.presetReverb) return
        val c = runCatching { DeviceCapsProbe.run(chain) }.getOrNull() ?: return
        DeviceCaps.active = c; caps.value = c; prefs.caps = c.toJson().toString()
        chain.forgetAll()
        ReassertLog.add("probe", chain.session, chain.pkg, "device capabilities probed", c.notes.joinToString("; ").ifEmpty { "all documented ranges accepted" })
    }

    fun setVerbose(on: Boolean) { prefs.verbose = on; Diag.verbose.value = on; Viz.forceFast = on || selfChecking; ReassertLog.add("verbose", null, null, if (on) "verbose logging on" else "verbose logging off") }

    fun updateProfile(f: (Profile) -> Profile) {
        val cls = route.value.cls
        val old = profiles.value[cls] ?: Profile()
        val f0 = f(old)
        // any hand edit of the effects ends the style highlight; applying a style (or a switch) does not
        val next = if (f0.style == old.style && (f0.space != old.space || f0.tone != old.tone)) f0.copy(style = null) else f0
        if (Diag.verbose.value && next != old) Diag.onChange(old, next, cls)
        profiles.value = profiles.value + (cls to next)
        recomputeActive()
        // the UI and the plan follow every step; storage and the effect writes run at most every 150 ms
        synchronized(dirtyClasses) { dirtyClasses += cls }
        commit.poke()
    }

    private val dirtyClasses = HashSet<DeviceClass>()
    private val commit = Throttle(scope, 150) {
        val cs = synchronized(dirtyClasses) { dirtyClasses.toList().also { dirtyClasses.clear() } }
        for (c in cs) profiles.value[c]?.let { prefs.saveProfile(c, it) }
        requestReassert(null, "settings changed")
    }

    /** Releases everything and attaches again to whatever is playing, with no debounce. */
    fun reattach() {
        scope.launch {
            lock.withLock { releaseAll("re-attach"); firstSeen.clear() }
            requestPoll()
        }
    }

    fun onSessionBroadcast(open: Boolean, pkg: String, session: Int) {
        if (session <= 0) return
        if (SessionFilter.isSystemPkg(pkg) || session in systemSessions) { noteSystemSkip(session, pkg, null); return }
        if (!appAllowed(pkg)) { if (skipLogged.add("app|$pkg|$session")) ReassertLog.add("skip", session, pkg, "app switched off"); return }
        if (open) closedSessions.remove(pkg) else closedSessions[pkg] = SystemClock.uptimeMillis()
        if (open && pkg in captured.value) { if (skipLogged.add("captured|$pkg|$session")) ReassertLog.add("skip", session, pkg, "handled by the capture engine"); return }
        if (open) broadcastSessions[session] = pkg else broadcastSessions.remove(session)
        ReassertLog.add(if (open) "OPEN" else "CLOSE", session, pkg, "session broadcast")
        scope.launch {
            lock.withLock {
                chains[session]?.let { c ->
                    if (open) { c.closedAt = 0; c.pkg = pkg } else if (c.closedAt == 0L) c.closedAt = System.currentTimeMillis()
                }
                if (!open) trimIdle(activeSessions() - session)
            }
            if (open) { fastAttach(pkg, "OPEN broadcast"); requestReassert(session, "OPEN broadcast") }
            requestPoll()
        }
    }

    fun requestPoll() { pollSignal.trySend(Unit) }

    fun requestReassert(session: Int?, reason: String) {
        pending.getOrPut(session ?: -1) { java.util.concurrent.ConcurrentHashMap.newKeySet() }.add(reason)
        reassertSignal.trySend(Unit)
    }

    // ------------------------------------------------------------ start

    private val am get() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val playbackCb = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            playing.value = configs.isNotEmpty()
            recheckJob?.cancel(); recheckJob = null; waiting.clear()
            // Track changes and thread hops show up here first: look immediately and re-check what we hold.
            scope.launch { runCatching { fastAttach(null, "playback callback") } }
            requestPoll()
        }
    }

    private val deviceCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = routeChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = routeChanged()
    }

    private fun routeChanged() {
        val r = Route.current(app)
        if (r == route.value) return
        route.value = r; recomputeActive()
        ReassertLog.add("route", null, null, "output now ${r.kind}: ${r.name}")
        val ae = autoEq.value
        if (ae != null) ReassertLog.add("autoeq", null, null, "AutoEQ switched to ${ae.profile.label}", "device ${r.name}")
        else if (r.cls == DeviceClass.HEADPHONES) ReassertLog.add("autoeq", null, null, "AutoEQ: no profile for ${r.name}", "${autoEqSaved.value.size} saved for other outputs")
        requestReassert(null, "route change")
        scope.launch { delay(NEW_SESSION_DEBOUNCE_MS); requestReassert(null, "route settled") }
        requestPoll()
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        am.registerAudioPlaybackCallback(playbackCb, main)
        am.registerAudioDeviceCallback(deviceCb, main)
        playing.value = am.activePlaybackConfigurations.isNotEmpty()
        scope.launch { pollLoop() }
        scope.launch { watchdogLoop() }
        scope.launch { reassertLoop() }
        scope.launch { Shell.state.collect { if (it == ShizukuState.READY) requestPoll() } }
        requestPoll()
    }

    // ------------------------------------------------------------ polling

    private fun active() = enabled.value && (playing.value || chains.isNotEmpty())

    private suspend fun pollLoop() {
        while (true) {
            if (active()) { withTimeoutOrNull(2000) { pollSignal.receive() } } else pollSignal.receive()
            runCatching { pollOnce() }.onFailure { ReassertLog.add("error", null, null, "poll failed", it.toString()) }
            delay(60)
        }
    }

    private fun pkgForUid(uid: Int): String =
        runCatching { app.packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull() ?: "uid:$uid"

    private fun label(pkg: String): String = when (pkg) {
        "com.spotify.music" -> "Spotify"
        "com.google.android.youtube", "app.morphe.android.youtube" -> "YouTube"
        else -> runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg.substringAfterLast('.'))
    }

    private data class ApiCfg(val uid: Int, val session: Int?, val usage: Int)

    private fun apiConfigs(): List<ApiCfg> = am.activePlaybackConfigurations.map { c ->
        val uid = runCatching { c.javaClass.getMethod("getClientUid").invoke(c) as Int }.getOrDefault(-1)
        val sid = runCatching { c.javaClass.getMethod("getSessionId").invoke(c) as Int }.getOrNull()?.takeIf { it > 0 }
        ApiCfg(uid, sid, c.audioAttributes.usage)
    }

    private fun usageOk(u: String) = u in setOf("USAGE_MEDIA", "USAGE_GAME", "USAGE_UNKNOWN", "?")

    private suspend fun fetchDump(): Pair<String, String> = coroutineScope {
        val a = async { Shell.exec("dumpsys audio") }
        val b = async { Shell.exec("dumpsys media.audio_flinger") }
        a.await().out to b.await().out
    }

    private suspend fun pollOnce() {
        val api = apiConfigs()
        playing.value = api.isNotEmpty()
        var afd: AfDump? = null
        var cfgs = emptyList<PlaybackCfg>()
        var afText = ""
        val readAt = SystemClock.uptimeMillis()
        if (Shell.ready) {
            val (aud, af) = fetchDump()
            afText = af
            afd = Parsers.parseAudioFlinger(af); lastAf = afd; lastAfText = af; lastAfAt = System.currentTimeMillis()
            cfgs = Parsers.parsePlayback(aud).filter { it.started }
        }
        val found = LinkedHashMap<String, Player>()   // key pkg|session
        fun add(p: Player) { found.putIfAbsent("${p.pkg}|${p.session}", p) }
        // active tracks straight from the mixer threads
        afd?.threads?.forEach { t ->
            t.tracks.filter { it.active && it.session > 0 && it.uid != null && it.uid != myUid }.forEach { tr ->
                if (SessionFilter.isSystem(tr.uid, null)) { noteSystemSkip(tr.session, pkgForUid(tr.uid!!), tr.uid); return@forEach }
                val cfg = cfgs.firstOrNull { it.uid == tr.uid && it.session == tr.session } ?: cfgs.firstOrNull { it.uid == tr.uid }
                val apiUsage = api.firstOrNull { it.uid == tr.uid && it.session == tr.session }?.usage ?: api.firstOrNull { it.uid == tr.uid }?.usage
                val usage = cfg?.usage ?: apiUsage?.let { Parsers.usageName(it.toString()) } ?: "?"
                add(Player(pkgForUid(tr.uid!!), tr.uid, tr.session, cfg == null || usageOk(cfg.usage), FingerprintParse.forSession(afd, tr.session), usage))
            }
        }
        // playbacks the flinger table did not explain: API session id, or the app's broadcast session
        val seenUids = found.values.map { it.uid }.toSet()
        val extra = if (cfgs.isNotEmpty()) cfgs.map { Triple(it.uid, it.session, Parsers.usageName(it.usage)) }
        else api.map { Triple(it.uid, it.session, Parsers.usageName(it.usage.toString())) }
        for ((uid, sess, usage) in extra) {
            if (uid in seenUids || uid == myUid || uid < 0) continue
            val pkg = pkgForUid(uid)
            if (SessionFilter.isSystem(uid, pkg)) { noteSystemSkip(sess, pkg, uid); continue }
            val s = sess ?: broadcastSessions.entries.firstOrNull { it.value == pkg }?.key
            add(Player(pkg, uid, s, usageOk(usage), s?.let { sid -> afd?.let { FingerprintParse.forSession(it, sid) } }, usage))
        }
        found.values.forEach { if (!SessionFilter.isSystem(it.uid, it.pkg)) noteSeen(it.pkg, it.usage) }
        // only the playback dump says who is really playing; without it the capture engine is off anyway
        playingSeenAt = readAt
        playingUids.value = cfgs.filter { it.uid != myUid && usageOk(Parsers.usageName(it.usage)) }.map { it.uid }.toSet()
        val list = found.values.filter { it.usageOk && appAllowed(it.pkg, it.usage) && !SessionFilter.isSystem(it.uid, it.pkg).also { sys -> if (sys) noteSystemSkip(it.session, it.pkg, it.uid) } }
        if (afd != null && pollCount++ % 5 == 0) refreshSideInfo(afd, afText)
        mediaSessionPkgs(list.filter { it.session != null && it.session !in chains && attachCandidate(it.uid, it.pkg, it.usage) }.map { it.pkg })
        lock.withLock { reconcile(list, afd) }
    }

    // ------------------------------------------------------------ per-app switches

    val appOverrides = MutableStateFlow<Map<String, AppChoice>>(emptyMap())
    val seenApps = MutableStateFlow<Map<String, SeenApp>>(emptyMap())
    private var seenSavedAt = 0L

    fun appAllowed(pkg: String, usage: String? = null) = AppPolicy.allowed(pkg, appOverrides.value, usage ?: seenApps.value[pkg]?.usage)

    private fun noteSeen(pkg: String, usage: String) {
        val old = seenApps.value[pkg]
        val now = System.currentTimeMillis()
        if (old != null && old.usage == usage && now - old.lastSeen < 60_000) return
        seenApps.value = seenApps.value + (pkg to SeenApp(pkg, usage, now))
        if (now - seenSavedAt > 5_000 || old == null) { seenSavedAt = now; prefs.appsSeen = AppPolicy.seenToJson(seenApps.value) }
    }

    /** Sets one app's engine choice; Off releases its chains at once. */
    fun setAppChoice(pkg: String, choice: AppChoice) {
        appOverrides.value = appOverrides.value + (pkg to choice)
        prefs.appOverrides = AppPolicy.overridesToJson(appOverrides.value)
        ReassertLog.add("app", null, pkg, "${choice.label} for ${label(pkg)}")
        if (choice == AppChoice.OFF) scope.launch {
            lock.withLock {
                for (c in chains.values.toList()) if (c.pkg == pkg) { c.release(); chains.remove(c.session); holders.remove(c.session); ReassertLog.add("release", c.session, pkg, "app switched off") }
                chainActive.value = chains.values.any { it.anyCreated }
            }
            requestPoll()
        } else requestPoll()
    }

    fun appLabel(pkg: String) = label(pkg)

    private val skipLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Sessions seen from system clients; any chain on one of them is released. */
    private val systemSessions = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** Remembers a system session and logs it once. */
    private fun noteSystemSkip(session: Int?, pkg: String, uid: Int?) {
        if (session != null && session > 0) systemSessions.add(session)
        if (skipLogged.add("$pkg|$session")) ReassertLog.add("skip", session, pkg, "skipped system session", "uid $uid, appId ${uid?.let { SessionFilter.appId(it) }}")
    }

    private suspend fun refreshSideInfo(afd: AfDump, afText: String) {
        val sa = SamsungParse.fromFlinger(afText)
        val saActive = afd.effects.any { e -> e.enabled == true && e.clients.any { it.control && (afd.pkgForPid(it.pid)?.contains("soundalive") == true) } }
        samsung.value = SamsungInfo(sa.dolby, saActive, sa.dolbyProfile)
        if (route.value.kind == "Bluetooth") {
            lastCodec = Parsers.parseBtCodec(Shell.exec("dumpsys bluetooth_manager | grep -i -B2 -A6 codec").out)
        } else lastCodec = null
    }

    // ------------------------------------------------------------ who gets a new chain

    @Volatile private var mediaPkgs: Set<String>? = null
    @Volatile private var mediaPkgsAt = 0L
    private val DEFAULT_OFF = listOf("weclient", "googlequicksearchbox", "audioplayer")

    private fun isDefaultOff(pkg: String) = pkg !in AppPolicy.MUSIC_PKGS && DEFAULT_OFF.any { pkg.contains(it) } || pkg == "android" || pkg.startsWith("com.samsung.") && pkg !in setOf("com.samsung.android.app.musicplayer", "com.sec.android.app.music")

    /** Cheap pre-check: a regular app with a media-like usage, no explicit switch and not on the default-off list. */
    private fun attachCandidate(uid: Int, pkg: String, usage: String): Boolean =
        (usage == "USAGE_MEDIA" || usage == "USAGE_UNKNOWN") && (appOverrides.value[pkg] ?: AppChoice.AUTO) == AppChoice.AUTO && !isDefaultOff(pkg) && !SessionFilter.isSystem(uid, pkg)

    /** Refreshes the set of packages that hold a MediaSession when one of [pkgs] is missing from it. */
    private suspend fun mediaSessionPkgs(pkgs: Collection<String>, urgent: Boolean = false) {
        if (pkgs.isEmpty()) return
        // one reading at a time: a second caller waits for it instead of judging by the old set
        mediaLock.withLock {
            val now = System.currentTimeMillis()
            val cur = mediaPkgs
            if (cur != null && pkgs.all { it in cur } && now - mediaPkgsAt < 10_000) return
            if (now - mediaPkgsAt < if (urgent) 100 else 1_000) return
            val viaApi = runCatching { (app.getSystemService(Context.MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager).getActiveSessions(null).map { it.packageName }.toSet() }.getOrNull()
            mediaPkgs = viaApi ?: if (Shell.ready) {
                val out = Shell.exec("dumpsys media_session").out
                Regex("""(?m)^\s*package=(\S+)""").findAll(out).map { it.groupValues[1] }.toSet()
            } else null
            mediaPkgsAt = now
        }
    }

    private val mediaLock = Mutex()
    /** Sessions rejected only for lack of a MediaSession since the last playback callback. */
    private val waiting = ConcurrentHashMap<Int, String>()
    @Volatile private var recheckJob: Job? = null

    /** A player often publishes its MediaSession just after its track starts, so look again shortly. */
    private fun waitForMediaSession(session: Int, pkg: String) {
        if (waiting.put(session, pkg) != null || recheckJob?.isActive == true) return
        recheckJob = scope.launch {
            var at = 0L
            for (next in RECHECK_MS) {
                delay(next - at); at = next
                val pkgs = waiting.filterKeys { it !in chains }.values.toSet()
                if (pkgs.isEmpty()) break
                runCatching { mediaSessionPkgs(pkgs, urgent = true); fastAttach(null, "media session re-check") }
                requestPoll()
            }
        }
    }

    /** True when a new chain may be built for this session; logs the reason once when it may not. */
    private fun canAttach(uid: Int, pkg: String, usage: String, session: Int?): Boolean {
        fun no(why: String): Boolean { if (skipLogged.add("attach|$pkg|$why")) ReassertLog.add("skip", session, pkg, why, "uid $uid, usage $usage"); return false }
        if (SessionFilter.isSystem(uid, pkg)) return no("system client")
        if (isCaptured(uid, pkg)) return no("handled by the capture engine")
        val o = appOverrides.value[pkg]
        if (o == AppChoice.OFF) return no("app switched off")
        val media = usage == "USAGE_MEDIA" || usage == "USAGE_GAME"
        if (o != null && o != AppChoice.AUTO) return if (media || usage == "USAGE_UNKNOWN") true else no("usage $usage")
        if (isDefaultOff(pkg)) return no("default-off app (enable it in the per-app switches)")
        if (!media && usage != "USAGE_UNKNOWN") return no("usage $usage")
        if (usage == "USAGE_GAME") return true
        val ms = mediaPkgs
        return if (ms == null) { if (usage == "USAGE_MEDIA") true else no("usage unknown and no media session info") }
        else if (pkg in ms) true else {
            if (usage == "USAGE_MEDIA" && session != null) waitForMediaSession(session, pkg)
            no("no active MediaSession")
        }
    }

    // ------------------------------------------------------------ instant attach

    private val latencyLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    private val sighted = ConcurrentHashMap<Int, Long>()

    private fun isMediaUsage(u: String) = u == "USAGE_MEDIA" || u == "USAGE_GAME"
    private fun realMedia(uid: Int, pkg: String, usage: String) = isMediaUsage(usage) && uid >= 0 && SessionFilter.appId(uid) >= SessionFilter.FIRST_APP_ID && !SessionFilter.isSystem(uid, pkg)

    private fun logLatency(c: SessionChain) {
        val allUp = c.failed.isEmpty() && c.slots.withIndex().all { (i, sl) -> !c.wanted.getOrElse(i) { false } || sl.fx != null }
        if (!allUp || !latencyLogged.add(c.session)) return
        val t0 = sighted[c.session] ?: firstSeen[c.session] ?: return
        ReassertLog.add("attach latency", c.session, c.pkg, "${System.currentTimeMillis() - t0} ms from first sighting to all effects enabled")
    }

    /** Re-pushes everything and enables it right now (resume, thread or track move). Lock must be held. */
    private fun pushNow(c: SessionChain, why: String) {
        val made = ensureChain(c)
        if ("Reverb" in made) probeCaps(c)
        val notes = c.push(plan(), force = true)
        c.stale = false
        afterPush(c)
        ReassertLog.add("reassert", c.session, c.pkg, "$why (immediate)", (made.map { "recreated $it" } + notes).joinToString("; "))
        logLatency(c)
    }

    /** A held chain became active again: push once if it missed a route change or an effect is missing or disabled. Lock must be held. */
    private fun resumeChain(c: SessionChain, why: String): Boolean {
        val broken = c.slots.indices.any { i -> val sl = c.slots[i]; (c.wanted.getOrElse(i) { false } && (sl.fx == null || c.handleProblem(i) != null)) }
        val push = broken || c.stale
        if (push) pushNow(c, "session active again ($why)")
        return push
    }

    // ------------------------------------------------------------ idle chains (lock held)

    /** Sessions with a track right now; their chains are never evicted. */
    private fun activeSessions(): Set<Int> = (lastPlayers.mapNotNull { it.session } + apiConfigs().mapNotNull { it.session }).toSet()

    private fun idleChains(keep: Set<Int>) = chains.values.filter { it.closedAt != 0L && it.session !in keep }

    private fun drop(c: SessionChain, kind: String, why: String) {
        c.release(); chains.remove(c.session); holders.remove(c.session)
        ReassertLog.add(kind, c.session, c.pkg, why)
    }

    private fun trimIdle(keep: Set<Int>) {
        for (s in ChainPolicy.evictions(idleChains(keep).map { IdleChain(it.session, it.pkg, it.closedAt) }))
            chains[s]?.let { drop(it, "evict", "idle chain released to stay within the limit") }
    }

    private fun releaseIdle(keep: Set<Int>, why: String): Int {
        val idle = idleChains(keep).sortedBy { it.closedAt }
        for (c in idle) drop(c, "evict", why)
        return idle.size
    }

    private fun logFailures(c: SessionChain) {
        for (s in c.failed) if (c.failLogged.add("${s.name}|${s.error}")) ReassertLog.add("fx fail", c.session, c.pkg, "could not create ${s.name}", s.error ?: "")
    }

    /** Creates what is missing; if the system refuses an effect while idle chains exist, frees them and tries once more. */
    private fun ensureChain(c: SessionChain): List<String> {
        val made = ArrayList(c.ensure())
        logFailures(c)
        if (c.failed.isNotEmpty() && releaseIdle(activeSessions() + c.session, "released all idle chains: an effect could not be created") > 0) {
            made += c.ensure()
            logFailures(c)
        }
        return made
    }

    suspend fun trimIdleChains() { lock.withLock { trimIdle(activeSessions()) } }

    suspend fun releaseIdleChains(why: String): Int = lock.withLock { releaseIdle(activeSessions(), why) }

    /** Builds a chain for [s] at once; -3 or init failures are retried every 50 ms for up to 2 s, then the normal retry path takes over. Lock must be held. */
    private fun createChain(s: Int, pkg: String, fp: Fingerprint?, real: Boolean, start: Long) {
        sighted.putIfAbsent(s, start)
        trimIdle(activeSessions() + s)
        val chain = SessionChain(s, pkg, myPid)
        chain.onTrouble = { c, reason -> onTrouble(c, reason) }
        chain.fingerprint = fp
        chain.realMedia = real
        chains[s] = chain   // registered first so a failure below can never strand its effects
        val made = try { ensureChain(chain) } catch (t: Throwable) { chain.release(); chains.remove(s); throw t }
        probeCaps(chain)
        val notes = try { chain.push(plan(), force = true) } catch (e: Throwable) { ReassertLog.add("error", s, pkg, "first push failed", e.toString()); emptyList() }
        afterPush(chain)
        ReassertLog.add("create", s, pkg, "new session", (made + notes + chain.hardFailed.map { "${it.name}: ${it.error}" }).joinToString("; "))
        if (made.isNotEmpty()) Viz.refresh("effects created", s)
        logLatency(chain)
        if (chain.retrying) fastRetry(chain, start) else scheduleRetry(chain)
    }

    private fun fastRetry(chain: SessionChain, start: Long) {
        scope.launch {
            while (System.currentTimeMillis() - start < FAST_RETRY_WINDOW_MS) {
                delay(FAST_RETRY_MS)
                val done = lock.withLock {
                    if (chains[chain.session] !== chain) return@withLock true
                    runCatching {
                        val made = ensureChain(chain)
                        if (made.isNotEmpty()) { probeCaps(chain); chain.push(plan(), force = true); afterPush(chain); Viz.refresh("effects created", chain.session) }
                    }
                    if (!chain.retrying) logLatency(chain)
                    !chain.retrying
                }
                if (done) return@launch
            }
            lock.withLock { if (chains[chain.session] === chain) { chain.retryStep = 0; scheduleRetry(chain) } }
        }
    }

    /**
     * Attaches right away to sessions that already have an active media/game track according to the playback API,
     * without waiting for the dump poll. System clients and sessions without a track are never touched.
     */
    private suspend fun fastAttach(onlyPkg: String?, why: String) {
        if (!enabled.value) return
        val start = System.currentTimeMillis()
        val cfgs = apiConfigs()
        mediaSessionPkgs(cfgs.filter { it.uid >= 0 && it.uid != myUid }.map { pkgForUid(it.uid) to it }.filter { (p, c) -> attachCandidate(c.uid, p, Parsers.usageName(c.usage.toString())) }.map { it.first })
        lock.withLock {
            for (cfg in cfgs) {
                if (cfg.uid < 0 || cfg.uid == myUid) continue
                val pkg = pkgForUid(cfg.uid)
                if (onlyPkg != null && pkg != onlyPkg) continue
                val usage = Parsers.usageName(cfg.usage.toString())
                if (!realMedia(cfg.uid, pkg, usage) || !appAllowed(pkg, usage)) { if (!SessionFilter.isSystem(cfg.uid, pkg) && !isMediaUsage(usage)) canAttach(cfg.uid, pkg, usage, cfg.session); continue }
                val s = cfg.session ?: broadcastSessions.entries.firstOrNull { it.value == pkg }?.key ?: continue
                if (s <= 0 || s in systemSessions) continue
                sighted.putIfAbsent(s, start)
                val c = chains[s]
                if (c != null) {
                    c.realMedia = true
                    if (c.closedAt != 0L) { c.closedAt = 0; c.pkg = pkg; resumeChain(c, why) }
                    continue
                }
                if (!canAttach(cfg.uid, pkg, usage, s)) continue
                createChain(s, pkg, null, true, start)
            }
            chainActive.value = chains.values.any { it.anyCreated }
        }
    }

    // ------------------------------------------------------------ reconcile (lock held)

    private var lastPlayers: List<Player> = emptyList()

    private fun reconcile(list: List<Player>, afd: AfDump?) {
        lastPlayers = list
        val now = System.currentTimeMillis()
        val on = enabled.value
        val targets = list.filter { it.session != null && it.session > 0 && it.session !in systemSessions }.distinctBy { it.session }.take(6)
        val targetIds = targets.map { it.session!! }.toSet()

        // chains that ended up on a system session (any earlier path) are released at once
        for (c in chains.values.toList()) if (c.session in systemSessions || SessionFilter.isSystemPkg(c.pkg) || !appAllowed(c.pkg) || c.pkg in captured.value) {
            c.release(); chains.remove(c.session); holders.remove(c.session)
            ReassertLog.add("release", c.session, c.pkg, "system, switched-off or captured app, effects removed")
        }
        // existing chains: reopen, hand over to the grace timer, or expire
        for (c in chains.values.toList()) {
            if (chains[c.session] !== c) continue
            val t = targets.firstOrNull { it.session == c.session }
            if (t != null) {
                if (realMedia(t.uid, t.pkg, t.usage)) c.realMedia = true
                var pushed = false
                if (c.closedAt != 0L) { c.closedAt = 0; pushed = resumeChain(c, "reconcile") }
                c.pkg = t.pkg
                val old = c.fingerprint
                if (t.fp != null) {
                    if (old != null && old != t.fp) {
                        ReassertLog.add("move", c.session, c.pkg, "${old.thread}/${old.trackId}/${old.sampleRate} -> ${t.fp.thread}/${t.fp.trackId}/${t.fp.sampleRate}")
                        if (!pushed) pushNow(c, "thread/track change")
                    }
                    c.fingerprint = t.fp
                }
            } else {
                // freshly attached from the playback API: the dump may not list the track yet
                if (c.closedAt == 0L && now - (sighted[c.session] ?: 0L) < 3_000L) continue
                val holdMs = if (c.realMedia) MEDIA_HOLD_MS else GRACE_MS
                if (c.closedAt == 0L) { c.closedAt = now; ReassertLog.add("grace", c.session, c.pkg, "no active track; keeping effects ${holdMs / 1000}s") }
                else if (now - c.closedAt > holdMs) { c.release(); chains.remove(c.session); holders.remove(c.session); ReassertLog.add("release", c.session, c.pkg, "grace expired") }
            }
        }
        trimIdle(activeSessions())
        // brand-new sessions: create at once, no debounce (-3 is retried every 50 ms for 2 s)
        if (on) for (t in targets) {
            val s = t.session!!
            if (chains.containsKey(s)) continue
            val seen = firstSeen.getOrPut(s) { now }
            if (!canAttach(t.uid, t.pkg, t.usage, s)) continue
            createChain(s, t.pkg, t.fp, realMedia(t.uid, t.pkg, t.usage), seen)
        }
        firstSeen.keys.retainAll(targetIds)
        sighted.keys.retainAll(chains.keys + targetIds); latencyLogged.retainAll(sighted.keys)
        chainActive.value = chains.values.any { it.anyCreated }
        statuses(list, afd)
    }

    /** Quick retries (200 ms, 500 ms, 1 s, then 2 s) for effects that failed to create. */
    private fun scheduleRetry(c: SessionChain) {
        if (!c.retrying) { c.retryStep = 0; return }
        val step = c.retryStep++
        if (step > 8) return
        val d = if (step < 3) longArrayOf(200, 500, 1000)[step] else 2000L
        scope.launch { delay(d); requestReassert(c.session, "create retry") }
    }

    private fun holderOf(af: AfDump, pid: Int): String = Verify.holderName(af, pid) { p ->
        runCatching { app.packageManager.getPackagesForUid(af.sessionRefs.firstOrNull { it.pid == p }?.uid ?: -1)?.firstOrNull() }.getOrNull()
    }

    private fun statuses(list: List<Player>, af: AfDump?) {
        val on = enabled.value
        val rows = list.map { p ->
            if (isCaptured(p.uid, p.pkg)) return@map PlayerRow(p.pkg, label(p.pkg), p.session, p.fp?.sampleRate,
                if (!on) PlayerState.OFF else if (captureLive) PlayerState.PROCESSED else PlayerState.WAITING, engine = EngineKind.CAPTURE)
            val c = p.session?.let { chains[it] }
            val h = p.session?.let { holders[it] }
            val st = when {
                !on -> PlayerState.OFF
                c == null || !c.anyCreated -> PlayerState.WAITING
                h != null -> PlayerState.BLOCKED
                else -> PlayerState.PROCESSED
            }
            PlayerRow(p.pkg, label(p.pkg), p.session, p.fp?.sampleRate, st, h?.holderPkg)
        }
        players.value = rows
        conflicts.value = holders.values.toList()
        currentApp.value = (rows.firstOrNull { it.state == PlayerState.PROCESSED } ?: rows.firstOrNull())?.pkg
        val rate = list.firstOrNull { it.fp != null }?.fp?.sampleRate
        output.value = OutputInfo(route.value, rate, lastCodec)
        Viz.target.value = rows.firstOrNull { it.state == PlayerState.PROCESSED }?.let { if (it.engine == EngineKind.CAPTURE) captureSession else it.session }
    }

    // ------------------------------------------------------------ re-assert

    private fun onTrouble(c: SessionChain, reason: String) {
        val now = System.currentTimeMillis()
        synchronized(c.lossTimes) {
            c.lossTimes.addLast(now)
            while (c.lossTimes.isNotEmpty() && now - c.lossTimes.first() > 30_000) c.lossTimes.removeFirst()
            if (c.lossTimes.size >= 4 && now >= c.holdOffUntil) {
                c.holdOffUntil = now + 10_000; c.contested = true
                ReassertLog.add("backoff", c.session, c.pkg, "another app keeps taking over; pausing re-asserts for 10 s", reason)
                return
            }
        }
        requestReassert(c.session, reason)
    }

    /** Coalesces for ~100 ms and then re-pushes parameters and the enabled state, with no debounce beyond that. */
    private suspend fun reassertLoop() {
        while (true) {
            reassertSignal.receive()
            val onlySettings = pending.values.flatten().all { it == "settings changed" }
            delay(if (onlySettings) 33 else COALESCE_MS)   // about 30 Hz while dragging, 100 ms otherwise
            val batch = HashMap<Int, Set<String>>()
            for (k in pending.keys.toList()) pending.remove(k)?.let { batch[k] = it }
            if (batch.isEmpty() || !enabled.value || selfChecking || comparing) continue
            val all = batch[-1] ?: emptySet()
            lock.withLock {
                val now = System.currentTimeMillis()
                for (c in chains.values.toList()) {
                    if (chains[c.session] !== c) continue
                    val reasons = (all + (batch[c.session] ?: emptySet()))
                    if (reasons.isEmpty()) continue
                    if (now < c.holdOffUntil) { continue }
                    // nothing is playing through an idle chain: it gets the new route's settings when it resumes
                    if (c.closedAt != 0L && reasons.all { it.startsWith("route") }) { c.stale = true; continue }
                    // internal triggers (our own effect callbacks and watchdog) never loop faster than every 300 ms per session
                    val internal = reasons.all { r -> INTERNAL.any { r.startsWith(it) } }
                    if (internal && now - c.lastAssertAt < MIN_INTERNAL_MS) {
                        val wait = MIN_INTERNAL_MS - (now - c.lastAssertAt) + 5
                        val r = reasons.first()
                        scope.launch { delay(wait); requestReassert(c.session, r) }
                        continue
                    }
                    val made = ensureChain(c)
                    if ("Reverb" in made) probeCaps(c)
                    if (made.isNotEmpty()) Viz.refresh("recreated ${made.joinToString()}", c.session)
                    val force = reasons.any { it !in SOFT_REASONS }
                    val notes = c.push(plan(), force = force)
                    c.stale = false
                    scheduleRetry(c)
                    afterPush(c)
                    if (force || made.isNotEmpty() || notes.isNotEmpty())
                        ReassertLog.add("reassert", c.session, c.pkg, reasons.sorted().joinToString(" + "), (made.map { "recreated $it" } + notes).joinToString("; "))
                }
            }
        }
    }

    // ------------------------------------------------------------ watchdog

    private suspend fun watchdogLoop() {
        while (true) {
            delay(WATCHDOG_MS)
            if (!enabled.value || chains.isEmpty() || selfChecking || comparing) continue
            runCatching { watchdogOnce() }.onFailure { ReassertLog.add("error", null, null, "watchdog failed", it.toString()) }
        }
    }

    private var watchdogTicks = 0
    private val healing = ConcurrentHashMap.newKeySet<Int>()

    private suspend fun watchdogOnce() {
        if (Shell.ready && System.currentTimeMillis() - lastAfAt > 1500) {
            val af = Shell.exec("dumpsys media.audio_flinger").out
            lastAf = Parsers.parseAudioFlinger(af); lastAfText = af; lastAfAt = System.currentTimeMillis()
        }
        val af = if (Shell.ready) lastAf else null
        lock.withLock {
            val now = System.currentTimeMillis()
            watchdogTicks++
            val pl = plan()
            val exp = booleanArrayOf(pl.dpOn, pl.reverb != null, pl.virt != null, pl.loudnessMb != null)
            var healthy = 0; var total = 0; var okSessions = 0; var idleSessions = 0; var badSessions = 0
            for (c in chains.values) {
                if (c.closedAt != 0L) { idleSessions++; continue }
                // no track on the session yet: nothing to verify, stay quiet
                if (af != null && af.threads.none { t -> t.tracks.any { it.session == c.session } } && lastPlayers.none { it.session == c.session }) { idleSessions++; continue }
                val problems = ArrayList<String>()
                var holderPid: Int? = null
                var holderEffect = ""
                var needHeal = false
                c.slots.forEachIndexed { i, s ->
                    val fx = s.fx
                    if (fx == null) { if (s.error == null) problems += "${s.name} missing"; return@forEachIndexed }
                    total++
                    val w = exp[i]
                    // switched off in the profile: disabled is the healthy state; make sure the chain follows
                    if (!w) { healthy++; if (c.wanted[i]) requestReassert(c.session, "settings changed"); return@forEachIndexed }
                    if (!c.wanted[i]) requestReassert(c.session, "settings changed")
                    // our own change is still settling
                    if (c.recentlyTouched(i)) { healthy++; return@forEachIndexed }
                    val id = runCatching { fx.id }.getOrNull() ?: run { problems += "${s.name} dead"; needHeal = true; return@forEachIndexed }
                    // 1. our own handle, checked directly every tick (needs no Shizuku)
                    val direct = c.handleProblem(i)
                    if (direct != null) { problems += "${s.name} $direct (handle, id $id)"; needHeal = true }
                    // 2. the dump, matching only the exact held id
                    var dumpOk = true
                    if (af != null) {
                        val type = runCatching { fx.descriptor.type.toString() }.getOrNull()
                        val chk = Verify.locate(af, id, c.session, type, myPid)
                        c.lastDumpIds[i] = chk.dumpIds; c.lastDumpMatch[i] = chk.matchedId
                        val idNote = "held id $id, dump ids ${chk.dumpIds.ifEmpty { "none" }}"
                        when {
                            !chk.present && chk.dumpIds.isNotEmpty() -> { problems += "${s.name} held id missing from dump, other instance(s) of ours present: leak ($idNote)"; needHeal = true; dumpOk = false }
                            !chk.present -> { if (w) { problems += "${s.name} not in dump ($idNote)"; needHeal = true; dumpOk = false } }
                            chk.holderPid != null -> { problems += "${s.name} no control ($idNote)"; holderPid = holderPid ?: chk.holderPid; if (holderEffect.isEmpty()) holderEffect = s.name; dumpOk = false }
                            !chk.weHaveControl -> { problems += "${s.name} no control (self, $idNote)"; needHeal = true; dumpOk = false }
                            chk.enabled != true -> {
                                problems += "${s.name} not enabled (self, $idNote)"; needHeal = true; dumpOk = false
                                if (c.lastEnableRc[i] == 0 && c.dumpLogged.add(id) && chk.matchedId != null)
                                    ReassertLog.add("dump", c.session, c.pkg, "${s.name} shows Enabled=n although setEnabled(true) returned 0", Parsers.effectBlock(lastAfText, chk.matchedId).take(4000))
                            }
                        }
                    }
                    if (direct == null && dumpOk) { c.misses[i] = 0; healthy++ }
                }
                if (problems.isEmpty()) {
                    okSessions++
                    holders.remove(c.session)
                    if (c.contested && now > c.holdOffUntil) c.contested = false
                    continue
                }
                badSessions++
                val hp = holderPid
                // "another app" only when the dump shows another pid holding control of one of our effects
                if (hp != null && af != null) holders[c.session] = Conflict(holderOf(af, hp), hp, holderEffect, c.session, c.pkg) else if (!needHeal) holders.remove(c.session)
                ReassertLog.add("watchdog", c.session, c.pkg, problems.joinToString(", "))
                if (now >= c.holdOffUntil) {
                    if (hp != null) onTrouble(c, "watchdog: ${problems.first()}")
                    if (needHeal) scheduleHeal(c.session)
                }
            }
            if (Diag.verbose.value && watchdogTicks % 20 == 0) ReassertLog.add("heartbeat", null, null, "watchdog alive: " + listOfNotNull(
                okSessions.takeIf { it > 0 }?.let { "$it healthy" },
                idleSessions.takeIf { it > 0 }?.let { "$it session${if (it == 1) "" else "s"} idle" },
                badSessions.takeIf { it > 0 }?.let { "$it with problems" },
            ).ifEmpty { listOf("no sessions") }.joinToString(", "), "$healthy of $total effect handles ok; registry ${EffectRegistry.count()} live")
            if (af != null) statuses(lastPlayers, af)
        }
    }

    // ------------------------------------------------------------ control repair

    /** After any push: if one of our handles lacks control or is not enabled, repair it (also on the slider path). */
    private fun afterPush(c: SessionChain) { if (c.unhealthy().isNotEmpty()) scheduleHeal(c.session) }

    /** Retries at 200 ms, 1 s, then every 3 s, each time looking at who holds control. */
    private fun scheduleHeal(session: Int) {
        if (!healing.add(session)) return
        healStep(session, 0)
    }

    private fun healStep(session: Int, step: Int) {
        val d = when (step) { 0 -> 200L; 1 -> 1000L; else -> 3000L }
        scope.launch {
            delay(d)
            val again = runCatching { healOnce(session, step) }.onFailure { ReassertLog.add("error", session, null, "heal failed", it.toString()) }.getOrDefault(false)
            if (again && step < 40) healStep(session, step + 1) else healing.remove(session)
        }
    }

    private suspend fun healOnce(session: Int, step: Int): Boolean {
        if (!enabled.value || selfChecking || comparing) return false
        if (Shell.ready && System.currentTimeMillis() - lastAfAt > 400) {
            val txt = Shell.exec("dumpsys media.audio_flinger").out
            if (txt.isNotEmpty()) { lastAf = Parsers.parseAudioFlinger(txt); lastAfText = txt; lastAfAt = System.currentTimeMillis() }
        }
        return lock.withLock {
            val c = chains[session] ?: return@withLock false
            if (c.closedAt != 0L) return@withLock false
            val af = if (Shell.ready) lastAf else null
            var again = false
            for (i in c.slots.indices) {
                val s = c.slots[i]; val fx = s.fx ?: continue
                if (!c.wanted[i]) continue
                if (c.handleProblem(i) == null && c.lastEnableRc[i] != -5) { c.misses[i] = 0; continue }
                val id = runCatching { fx.id }.getOrNull() ?: -1
                val type = c.typeOf(i)
                var conflict = false
                val strays = EffectRegistry.others(session, type, fx)
                if (strays.isNotEmpty()) {
                    val n = EffectRegistry.releaseEntries(strays)
                    ReassertLog.add("leak", session, c.pkg, "released $n stray ${s.name} instance(s) of ours", strays.joinToString { "${it.purpose} id ${it.id}" })
                } else if (af != null) {
                    val chk = Verify.locate(af, id, session, type, myPid)
                    val hp = chk.holderPid
                    if (hp != null) {
                        conflict = true
                        holders[session] = Conflict(holderOf(af, hp), hp, s.name, session, c.pkg)
                        if (step == 0) ReassertLog.add("conflict", session, c.pkg, "another app holds control of ${s.name}", "pid $hp")
                    } else if (chk.dumpIds.any { it != id }) {
                        ReassertLog.add("orphan", session, c.pkg, "orphan holds control of ${s.name}; hard reset of the session", "held id $id, dump ids ${chk.dumpIds}")
                        hardResetSession(c)
                        return@withLock false
                    }
                }
                c.push(plan(), force = true)
                if (c.handleProblem(i) == null && c.lastEnableRc[i] != -5) {
                    if (!conflict) holders.remove(session)
                    ReassertLog.add("repair", session, c.pkg, "${s.name} control and enable restored", "step $step")
                } else {
                    again = true
                    if (!conflict && step >= 1) selfMiss(c, i, s.name, id, "heal step $step")
                }
            }
            again
        }
    }

    /** Releases everything we hold on one session, forces a collection and lets the next poll rebuild it. Lock held. */
    private fun hardResetSession(c: SessionChain) {
        chains.remove(c.session); holders.remove(c.session)
        c.release()
        val n = EffectRegistry.releaseSession(c.session)
        System.gc()
        ReassertLog.add("reset", c.session, c.pkg, "hard reset of the session", "released ${n} registered instance(s)")
        Viz.refresh("hard reset", c.session)
        scope.launch { delay(300); requestPoll() }
    }

    /** Releases every registered effect and tap, waits 300 ms and rebuilds; the debug menu's "Release ALL effects". */
    fun hardReset() {
        scope.launch {
            lock.withLock {
                val n = chains.size
                releaseAll("hard reset")
                val extra = EffectRegistry.releaseAll()
                System.gc()
                ReassertLog.add("reset", null, null, "hard reset: released everything", "$n chain(s), $extra other registered instance(s)")
            }
            delay(300)
            lock.withLock { firstSeen.clear() }
            Viz.refresh("hard reset")
            requestPoll()
        }
    }

    /** Counts a self-inflicted miss; after two re-asserts that did not help, recreates the effect. Lock held. */
    private fun selfMiss(c: SessionChain, i: Int, name: String, heldId: Int, idNote: String) {
        if (++c.misses[i] < 3) return
        val (old, new) = c.recreateSlot(i)
        c.push(plan(), force = true)
        ReassertLog.add("escalated", c.session, c.pkg, "escalated: recreated $name, old id ${old ?: heldId} \u2192 new id ${new ?: "none"}", idNote)
        Viz.refresh("escalated recreate of $name", c.session)
    }

    private fun releaseAll(why: String) {
        if (chains.isNotEmpty()) ReassertLog.add("release", null, null, "all effects ($why)")
        chains.values.forEach { it.release() }
        chains.clear(); holders.clear(); firstSeen.clear()
        Viz.refresh("effects released ($why)")
        chainActive.value = false
        players.value = players.value.map { it.copy(state = if (enabled.value) PlayerState.WAITING else PlayerState.OFF, blockedBy = null) }
        conflicts.value = emptyList()
    }

    /** Session shown in the Pipeline conflict menu: the package whose app info to open. */
    fun conflictPackage(): String? = conflicts.value.firstOrNull()?.holderPkg?.takeIf { it.contains('.') }

    // ------------------------------------------------------------ diagnostics

    suspend fun diagnosticsChains(): org.json.JSONArray = lock.withLock { org.json.JSONArray(chains.values.map { it.describe() }) }

    /**
     * Sweeps each effect on the active session: bypass, then the effect at its maximum, measuring the Visualizer
     * level and brightness for each. Everything is restored afterwards.
     */
    suspend fun selfCheck() {
        if (selfChecking) return
        Diag.selfCheck.value = emptyList()
        val chain = lock.withLock { chains.values.firstOrNull { it.closedAt == 0L && it.anyCreated } }
        if (chain == null) { Diag.selfCheckStatus.value = "No active session. Start playback, wait for Processed, then run again."; return }
        selfChecking = true; Viz.forceFast = true
        val results = ArrayList<SelfCheckResult>()
        try {
            val zero = Grid.zeros()
            val edges = Grid.EDGES
            val binaural = route.value.cls == DeviceClass.HEADPHONES
            val full = ReverbMath.toParams(RoomPreset.CATHEDRAL.controls.copy(wet = 1f), 1f)
            val v100 = (Layers.userCurve(EqMath.shapeGains(EqShape.V, 100)).zip(Layers.bassShelf(10f, Layers.BASS_FREQ_DEFAULT)) { x, y -> x + y }).toFloatArray()
            val tests = listOf(
                "Reverb" to EffectPlan(full, null, zero, edges, 0f, false, null),
                "Virtualizer" to EffectPlan(null, VirtParams(binaural, 1000), zero, edges, 0f, false, null),
                "Equalizer" to EffectPlan(null, null, v100, edges, 0f, false, null),
                "Loudness" to EffectPlan(null, null, zero, edges, 0f, false, 1000),
            )
            for ((name, maxPlan) in tests) {
                Diag.selfCheckStatus.value = "Running: $name, bypass"
                lock.withLock { chain.ensure(); chain.push(maxPlan, bypass = true, force = true) }
                delay(500); val t0 = System.currentTimeMillis(); delay(1500)
                val base = Viz.averageSince(t0)
                Diag.selfCheckStatus.value = "Running: $name, maximum"
                lock.withLock { chain.push(maxPlan, force = true) }
                delay(500); val t1 = System.currentTimeMillis(); delay(1500)
                val eff = Viz.averageSince(t1)
                val note = when {
                    base == null || eff == null -> "no signal from the Visualizer (silence, or the Visualizer could not attach)"
                    name == "Virtualizer" -> "Visualizer is a mono mix, so stereo widening barely shows as a level change"
                    name == "Equalizer" -> "pre-EQ at V-shape 100% plus 10 dB bass; limiter off for this test"
                    else -> ""
                }
                val r = SelfCheckResult(name, base?.first, eff?.first, base?.second, eff?.second, minOf(base?.third ?: 0, eff?.third ?: 0), note)
                results += r; Diag.selfCheck.value = results.toList()
                Diag.trace("selfcheck $name: rms ${r.baselineDb} -> ${r.effectDb} (${r.deltaDb}), centroid ${r.baselineHz} -> ${r.effectHz}; $note")
                ReassertLog.add("selfcheck", chain.session, chain.pkg, "$name: ${r.deltaDb?.let { "%+.1f dB".format(it) } ?: "no signal"}${r.deltaHz?.let { ", %+.0f Hz".format(it) } ?: ""}")
            }
            Diag.selfCheckStatus.value = "Done"
        } catch (t: Throwable) {
            Diag.selfCheckStatus.value = "Failed: $t"
        } finally {
            lock.withLock { chain.ensure(); chain.push(plan(), force = true) }
            selfChecking = false; Viz.forceFast = Diag.verbose.value
        }
    }
}
