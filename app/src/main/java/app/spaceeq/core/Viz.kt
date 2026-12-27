package app.spaceeq.core

import android.media.audiofx.Visualizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.sqrt

/** Smoothed 0..1 levels: overall RMS and three FFT bands. */
data class VizFrame(val rms: Float = 0f, val bass: Float = 0f, val mid: Float = 0f, val high: Float = 0f, val rmsDb: Float = -120f, val centroid: Float = 0f)

/** A raw (unsmoothed) level reading. */
data class VizSnap(val ts: Long, val rmsDb: Double, val centroid: Double)

/** Visualizer tap on the session being processed. Fast while the UI is visible, once a second otherwise. */
object Viz {
    val frame = MutableStateFlow(VizFrame())
    val target = MutableStateFlow<Int?>(null)
    @Volatile var uiVisible = false
    /** Keeps the fast poll rate with the UI hidden (verbose logging, self-check). */
    @Volatile var forceFast = false
    private val ring = java.util.ArrayDeque<VizSnap>()

    @Synchronized private fun push(s: VizSnap) { if (ring.size >= 150) ring.removeFirst(); ring.addLast(s) }

    /** Nearest reading with signal to the given time, within 400 ms. */
    @Synchronized fun snapshotAt(ts: Long): VizSnap? =
        ring.filter { it.rmsDb > -60 }.minByOrNull { kotlin.math.abs(it.ts - ts) }?.takeIf { kotlin.math.abs(it.ts - ts) < 400 }

    /** Average over readings with signal since the given time. */
    @Synchronized fun averageSince(ts: Long): Triple<Double, Double, Int>? {
        val l = ring.filter { it.ts >= ts && it.rmsDb > -60 }
        if (l.isEmpty()) return null
        return Triple(l.map { it.rmsDb }.average(), l.map { it.centroid }.average(), l.size)
    }
    val available = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var session: Int? = null

    /** What the tap is doing, for the diagnostics export. */
    data class State(
        val session: Int?, val attachedTo: Int?, val enabled: Boolean, val captureSize: Int, val lastDataAt: Long,
        val lastSignalAt: Long, val recreates: Int, val usingGlobal: Boolean, val error: String?,
    )
    val state = MutableStateFlow(State(null, null, false, 0, 0, 0, 0, false, null))
    @Volatile private var recreates = 0

    fun start() {
        scope.launch { target.collect { s -> if (s != session) { session = s; recreates = 0; restart(s) } } }
    }

    /** Drops and recreates the Visualizer; called when sessions or effects were recreated. */
    fun refresh(reason: String, forSession: Int? = null) {
        val s = session ?: return
        if (forSession != null && forSession != s) return
        ReassertLog.add("viz", s, null, "visualizer re-attach", reason)
        scope.launch { restart(s) }
    }

    @Synchronized private fun restart(s: Int?) {
        job?.cancel()
        if (s == null) { frame.value = VizFrame(); state.value = state.value.copy(session = null, attachedTo = null, enabled = false); return }
        job = scope.launch {
            var useGlobal = false
            var silentRounds = 0
            while (isActive) {
                var v: Visualizer? = null
                var regHandle = -1L
                val tgt = if (useGlobal) 0 else s
                try {
                    v = Visualizer(tgt).also { it.captureSize = 1024; it.enabled = true }
                    val vv = v
                    regHandle = EffectRegistry.trackOther("visualizer", tgt, "visualizer for s$s") { runCatching { vv.enabled = false; vv.release() } }
                    available.value = true
                    state.value = State(s, tgt, true, v.captureSize, state.value.lastDataAt, state.value.lastSignalAt, recreates, useGlobal, null)
                    val wave = ByteArray(1024); val fft = ByteArray(1024)
                    val sr = (v.samplingRate / 1000).coerceAtLeast(8000)
                    var cur = VizFrame()
                    var lastSignal = System.currentTimeMillis()
                    val limit = if (silentRounds < 4) 4000L else 15000L
                    while (isActive) {
                        val now = System.currentTimeMillis()
                        if (v.getWaveForm(wave) == Visualizer.SUCCESS && v.getFft(fft) == Visualizer.SUCCESS) {
                            SpectrumTap.offerVisualizer(fft, sr, now)
                            val m = measure(wave, fft, sr)
                            cur = smooth(cur, m)
                            frame.value = cur
                            push(VizSnap(now, m.rmsDb.toDouble(), m.centroid.toDouble()))
                            if (m.rmsDb > -70f) { lastSignal = now; silentRounds = 0 }
                            state.value = state.value.copy(lastDataAt = now, lastSignalAt = if (m.rmsDb > -70f) now else state.value.lastSignalAt)
                        }
                        // data stopped while audio plays: the tap went stale, so recreate it (the global mix every other time)
                        if (now - lastSignal > limit && Engine.playing.value) break
                        delay(if (uiVisible || forceFast) 33 else 1000)
                    }
                    if (!isActive) break
                    silentRounds++; recreates++; useGlobal = !useGlobal && silentRounds % 2 == 1
                    ReassertLog.add("viz", s, null, "visualizer silent while playing; re-attaching", if (useGlobal) "falling back to the global mix" else "session tap")
                } catch (t: Throwable) {
                    available.value = false; frame.value = VizFrame()
                    state.value = state.value.copy(enabled = false, error = t.toString())
                    delay(1500); useGlobal = !useGlobal
                } finally { if (regHandle >= 0) EffectRegistry.untrack(regHandle); runCatching { v?.enabled = false; v?.release() } }
            }
        }
    }

    private fun smooth(a: VizFrame, b: VizFrame): VizFrame {
        fun f(x: Float, y: Float) = if (y > x) x + (y - x) * .6f else x + (y - x) * .2f
        return VizFrame(f(a.rms, b.rms), f(a.bass, b.bass), f(a.mid, b.mid), f(a.high, b.high), b.rmsDb, b.centroid)
    }

    fun measure(wave: ByteArray, fft: ByteArray, sampleRate: Int): VizFrame {
        var sum = 0.0
        for (b in wave) { val x = ((b.toInt() and 0xff) - 128) / 128.0; sum += x * x }
        val rms = sqrt(sum / wave.size).toFloat()
        val bins = fft.size / 2
        val hz = sampleRate / 2f / bins
        var num = 0.0; var den = 0.0
        for (k in 1 until bins) { val m = hypot(fft[2 * k].toDouble(), fft[2 * k + 1].toDouble()); num += m * k * hz; den += m }
        val centroid = if (den < 1e-6) 0f else (num / den).toFloat()
        val rmsDb = (20.0 * kotlin.math.log10(maxOf(rms.toDouble(), 1e-6))).toFloat()
        fun band(lo: Float, hi: Float): Float {
            var acc = 0f; var n = 0
            for (k in 1 until bins) {
                val f = k * hz
                if (f < lo || f >= hi) continue
                acc += hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat()); n++
            }
            return if (n == 0) 0f else sqrt((acc / n / 90f).coerceIn(0f, 1f))
        }
        return VizFrame(sqrt((rms * 3f).coerceIn(0f, 1f)), band(20f, 250f), band(250f, 2000f), band(2000f, 10000f), rmsDb, centroid)
    }
}
