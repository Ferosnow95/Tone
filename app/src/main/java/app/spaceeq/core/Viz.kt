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
    private var session: Int? = null

    fun start() {
        scope.launch { target.collect { s -> if (s != session) { session = s; restart(s) } } }
    }

    private fun restart(s: Int?) {
        job?.cancel()
        if (s == null) { frame.value = VizFrame(); return }
        job = scope.launch {
            var v: Visualizer? = null
            try {
                v = Visualizer(s).also { it.captureSize = 1024; it.enabled = true }
                available.value = true
                val wave = ByteArray(1024); val fft = ByteArray(1024)
                val sr = (v.samplingRate / 1000).coerceAtLeast(8000)
                var cur = VizFrame()
                while (isActive) {
                    if (v.getWaveForm(wave) == Visualizer.SUCCESS && v.getFft(fft) == Visualizer.SUCCESS) {
                        val m = measure(wave, fft, sr)
                        cur = smooth(cur, m)
                        frame.value = cur
                        push(VizSnap(System.currentTimeMillis(), m.rmsDb.toDouble(), m.centroid.toDouble()))
                    }
                    delay(if (uiVisible || forceFast) 33 else 1000)
                }
            } catch (t: Throwable) {
                available.value = false; frame.value = VizFrame()
            } finally { runCatching { v?.enabled = false; v?.release() } }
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
