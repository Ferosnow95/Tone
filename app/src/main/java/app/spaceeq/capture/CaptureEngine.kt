package app.spaceeq.capture

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import app.spaceeq.core.FxId
import app.spaceeq.core.FxState
import app.spaceeq.core.FxStatus
import app.spaceeq.core.IrMode
import app.spaceeq.core.ReassertLog
import app.spaceeq.core.SpectrumTap
import me.timschneeberger.rootlessjamesdsp.interop.JamesDspWrapper
import me.timschneeberger.rootlessjamesdsp.interop.JdspImpResToolbox
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Reads captured audio from the helper's pipe, runs it through libjamesdsp and plays it on [sessionId].
 *
 * [start], [apply] and [close] belong to one control thread. The audio thread does not allocate; it sees changes
 * through volatile fields, and the native engine is only entered with a bounded try-lock. Slow native changes
 * (crossfeed, convolver) first fade the audio thread to the unprocessed signal.
 */
class CaptureEngine(private val ctx: Context, private val sessionId: Int) {
    private var handle = 0L
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var pipe: ParcelFileDescriptor? = null
    private var applied: CapturePlan? = null
    private var hrtfLoaded = false
    var convolverError: String? = null; private set

    @Volatile private var running = false
    /** True once the audio thread has stopped on its own (pipe closed or an error). */
    @Volatile var failed: String? = null; private set
    @Volatile private var gainL = 1f
    @Volatile private var gainR = 1f
    @Volatile var compare = false
    @Volatile private var gate = false
    @Volatile private var gateAck = false

    /** Uptime of the last block read and of the last block that was not digital silence. */
    @Volatile var lastBlockAt = 0L; private set
    @Volatile var lastSignalAt = 0L; private set
    @Volatile var startedAt = 0L; private set
    @Volatile var underruns = 0; private set
    @Volatile var reductionDb = 0f; private set
    @Volatile var missedBlocks = 0; private set
    /** Largest limiter gain reduction of the whole run. */
    @Volatile var maxReductionDb = 0f; private set

    // linear peaks accumulated by the audio thread, taken by the control thread
    private val peakBits = Array(6) { AtomicInteger() }
    private fun raise(i: Int, v: Float) {
        val a = peakBits[i]
        while (true) {
            val old = a.get()
            if (v <= Float.fromBits(old) || a.compareAndSet(old, v.toRawBits())) return
        }
    }
    /** Returns and clears the peaks since the last call. */
    fun takePeaks(input: FloatArray, pre: FloatArray, output: FloatArray) {
        for (ch in 0..1) {
            input[ch] = Float.fromBits(peakBits[ch].getAndSet(0))
            pre[ch] = Float.fromBits(peakBits[2 + ch].getAndSet(0))
            output[ch] = Float.fromBits(peakBits[4 + ch].getAndSet(0))
        }
    }

    private val fx = FxStage()
    @Volatile private var invalid = false

    private fun direct() = ByteBuffer.allocateDirect(CaptureUserService.BLOCK_BYTES).order(ByteOrder.nativeOrder())

    /** Builds the engine and the output track and applies [plan]; audio flows after [start]. */
    fun prepare(plan: CapturePlan) {
        handle = JamesDspWrapper.alloc(fx.callbacks)
        check(handle != 0L) { "native engine could not be created" }
        JamesDspWrapper.setSamplingRate(handle, CaptureUserService.RATE.toFloat(), false)
        // the first block sizes the native buffers, which must not happen on the audio thread
        JamesDspWrapper.tryProcessFloatDirect(handle, direct(), direct(), FRAMES)
        apply(plan)

        val format = AudioFormat.Builder().setSampleRate(CaptureUserService.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()
        val min = AudioTrack.getMinBufferSize(CaptureUserService.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setSessionId(sessionId)
            .setBufferSizeInBytes(maxOf(min, CaptureUserService.BLOCK_BYTES * 2))
            .build()
    }

    /** Takes ownership of [source]. */
    fun start(source: ParcelFileDescriptor) {
        pipe = source
        running = true
        startedAt = SystemClock.uptimeMillis(); lastBlockAt = startedAt; lastSignalAt = startedAt
        thread = Thread({ loop(source) }, "tone-dsp").also { it.start() }
    }

    fun apply(plan: CapturePlan) {
        val old = applied
        gainL = BlockMath.linear(plan.gainLeftDb); gainR = BlockMath.linear(plan.gainRightDb)
        if (handle == 0L) return
        if (old == null || old.graphicEq != plan.graphicEq) JamesDspWrapper.setGraphicEq(handle, plan.graphicEq != null, plan.graphicEq ?: "GraphicEQ: ")
        if (old == null || old.postGainDb != plan.postGainDb) JamesDspWrapper.setPostGain(handle, plan.postGainDb)
        if (old == null || old.truePeak != plan.truePeak) JamesDspWrapper.setLimiterTruePeak(handle, plan.truePeak)
        if (old == null || old.limiterThresholdDb != plan.limiterThresholdDb || old.limiterReleaseMs != plan.limiterReleaseMs)
            JamesDspWrapper.setLimiter(handle, plan.limiterThresholdDb, plan.limiterReleaseMs)
        if (old == null || old.widen != plan.widen) JamesDspWrapper.setStereoEnhancement(handle, plan.widen != null, (plan.widen ?: 0).toFloat())
        if (fx.needsFade(old?.fx, plan.fx)) gated { fx.apply(handle, old?.fx, plan.fx) }
        // a change of settings alone is taken over directly
        else if (old?.fx != plan.fx) fx.apply(handle, old?.fx, plan.fx)
        // one engine reverb: the chosen studio preset, else the stand-in for an Android reverb that would not attach
        val reverb = plan.fx.reverbPreset ?: plan.nativeReverb
        val before = old?.let { it.fx.reverbPreset ?: it.nativeReverb }
        if (reverb != before) gated {
            val ok = JamesDspWrapper.setReverb(handle, reverb != null, reverb ?: 0)
            FxStatus.set(FxId.ENGINE_REVERB, if (!ok) FxState.Failed("the engine refused the reverb preset") else reverb?.let { FxState.Ok })
        }
        if (old?.crossfeedMode != plan.crossfeedMode) gated { crossfeed(plan.crossfeedMode) }
        if (old == null || old.convolverFile != plan.convolverFile || (plan.convolverFile != null && (old.fx.irMode != plan.fx.irMode || old.fx.irNormalise != plan.fx.irNormalise))) {
            gated { convolver(plan.convolverFile, plan.fx.irMode, plan.fx.irNormalise) }
            FxStatus.set(FxId.CONVOLVER, convolverError?.let { FxState.Failed(it) } ?: plan.convolverFile?.let { FxState.Ok })
            if (plan.convolverFile != null) ReassertLog.add("capture", sessionId, null,
                convolverError?.let { "convolver failed: $it" } ?: "convolver loaded", plan.convolverFile)
        }
        applied = plan
    }

    /**
     * Called on the control thread. A script giving invalid samples is switched off inside the engine; anything else
     * doing so stays in the filters, so the engine counts as failed.
     */
    fun checkOutput() {
        if (handle != 0L) applied?.fx?.scripts?.let { fx.checkScripts(handle, it) }
        if (!invalid || failed != null) return
        val why = "the engine produced invalid audio"
        FxStatus.set(FxId.ENGINE, FxState.Failed(why))
        failed = why
    }

    /** Media volume below full scale, as positive dB. */
    fun setVolume(loudnessDb: Double, safetyDb: Double) { if (handle != 0L) fx.setVolume(handle, loudnessDb, safetyDb) }

    /** Estimated level in dBA and the guard's gain reduction, 0 when ear safety is off. */
    fun safetyLevel(): Pair<Float, Float> =
        if (handle == 0L || applied?.fx?.safety == null) 0f to 0f
        else JamesDspWrapper.getEarSafetyEstimatedDba(handle) to JamesDspWrapper.getEarSafetyReductionDb(handle)

    private fun gated(block: () -> Unit) {
        if (!running) { block(); return }
        gateAck = false; gate = true
        val until = SystemClock.uptimeMillis() + 300
        while (!gateAck && running && SystemClock.uptimeMillis() < until) Thread.sleep(5)
        try { block() } finally { gate = false }
    }

    private fun crossfeed(mode: Int?) {
        if (mode != null && mode >= 2 && !hrtfLoaded) hrtfLoaded = runCatching {
            JamesDspWrapper.loadHrtfBlobs(ctx.assets.open("hrtf_short.flac").use { it.readBytes() }, ctx.assets.open("hrtf_long.flac").use { it.readBytes() })
        }.getOrDefault(false)
        JamesDspWrapper.setCrossfeed(handle, mode != null, mode ?: 0, 0, 0)
    }

    private fun convolver(id: String?, mode: IrMode, normalise: Boolean) {
        convolverError = null
        fun off() { JamesDspWrapper.setConvolver(handle, false, FloatArray(0), 0, 0) }
        if (id == null) { off(); return }
        val file = Convolvers.file(ctx, id) ?: run { convolverError = "impulse response is missing"; off(); return }
        val info = IntArray(4)
        val ir = JdspImpResToolbox.ReadImpulseResponseToFloat(file.path, CaptureUserService.RATE, info, mode.ordinal, intArrayOf(-80, -100, 0, 0, 0, 0))
        if (ir == null || info[1] <= 0) { convolverError = "impulse response could not be read"; off(); return }
        if (normalise) IrNorm.normalise(ir, info[0], info[1])
        if (!JamesDspWrapper.setConvolver(handle, true, ir, info[0], info[1])) convolverError = "impulse response was rejected"
    }

    private fun loop(source: ParcelFileDescriptor) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val out = track ?: return
        val inBytes = direct(); val preBytes = direct(); val wetBytes = direct(); val outBytes = direct()
        val inView = inBytes.asFloatBuffer(); val preView = preBytes.asFloatBuffer(); val wetView = wetBytes.asFloatBuffer(); val outView = outBytes.asFloatBuffer()
        val input = FloatArray(SAMPLES); val pre = FloatArray(SAMPLES); val mixed = FloatArray(SAMPLES); val original = FloatArray(SAMPLES); val silence = FloatArray(SAMPLES)
        val inPeak = FloatArray(2); val prePeak = FloatArray(2); val outPeak = FloatArray(2)
        var lastL = gainL; var lastR = gainR
        var dry = 0f          // share of the unprocessed signal
        var ab = 0f           // share of the A/B original
        var fadeIn = 1f       // share of silence left to fade out
        var msOut = 0f; var msIn = 0f; var peakHold = 0f; var abGain = 1f
        var silentBlocks = 0
        var paused = false
        var reason = "capture pipe closed"
        try {
            val channel = FileInputStream(source.fileDescriptor).channel
            out.play()
            val underrunBase = out.underrunCount
            read@ while (running) {
                inBytes.clear()
                while (inBytes.hasRemaining()) if (channel.read(inBytes) < 0) break@read
                val now = SystemClock.uptimeMillis()
                lastBlockAt = now
                inView.position(0); inView.get(input)
                BlockMath.peaks(input, FRAMES, inPeak)
                val peak = maxOf(inPeak[0], inPeak[1])
                if (peak > 0f) lastSignalAt = now
                raise(0, inPeak[0]); raise(1, inPeak[1])

                silentBlocks = if (peak < SILENCE) silentBlocks + 1 else 0
                if (silentBlocks > GATE_BLOCKS) {
                    if (!paused) { out.pause(); out.flush(); paused = true }
                    if (gate) { dry = 1f; gateAck = true }
                    continue
                }
                if (paused) { out.play(); paused = false; fadeIn = 1f }

                val l = gainL; val r = gainR
                BlockMath.gain(input, pre, FRAMES, lastL, lastR, l, r)
                lastL = l; lastR = r
                fx.filter(pre, FRAMES)

                val gating = gate
                var processed = false
                if (!(gating && dry >= 1f)) {
                    preView.position(0); preView.put(pre)
                    processed = JamesDspWrapper.tryProcessFloatDirect(handle, preBytes, wetBytes, FRAMES)
                    if (!processed) missedBlocks++
                }
                if (processed) {
                    wetView.position(0); wetView.get(mixed)
                    if (!fx.guard(mixed, FRAMES)) invalid = true
                    JamesDspWrapper.getPreLimiterPeaks(handle, prePeak)
                    reductionDb = JamesDspWrapper.getLimiterGainReductionDb(handle)
                    if (abs(reductionDb) > abs(maxReductionDb)) maxReductionDb = reductionDb
                    dry = BlockMath.crossfade(mixed, pre, FRAMES, dry, if (gating) 1f else 0f, FADE)
                } else {
                    pre.copyInto(mixed)
                    BlockMath.peaks(pre, FRAMES, prePeak)
                    reductionDb = 0f
                    dry = 1f
                }
                if (gating && dry >= 1f) gateAck = true
                raise(2, prePeak[0]); raise(3, prePeak[1])

                if (peak >= SILENCE) {
                    msOut += (BlockMath.meanSquare(mixed, FRAMES) - msOut) * RMS_STEP
                    msIn += (BlockMath.meanSquare(input, FRAMES) - msIn) * RMS_STEP
                }
                peakHold = maxOf(peak, peakHold * .98f)
                val wantAb = if (compare) 1f else 0f
                if (ab > 0f || wantAb > 0f) {
                    val next = BlockMath.compareGain(msOut, msIn, peakHold)
                    BlockMath.gain(input, original, FRAMES, abGain, abGain, next, next)
                    abGain = next
                    // the ramp starts at the previous block's gain, which may be too high for this block's peak
                    for (i in original.indices) original[i] = original[i].coerceIn(-1f, 1f)
                    ab = BlockMath.crossfade(mixed, original, FRAMES, ab, wantAb, FADE)
                }
                if (fadeIn > 0f) fadeIn = BlockMath.crossfade(mixed, silence, FRAMES, fadeIn, 0f, FADE)
                if (!fx.guard(mixed, FRAMES)) invalid = true
                for (i in mixed.indices) mixed[i] = mixed[i].coerceIn(-1f, 1f)
                if (SpectrumTap.wanted) SpectrumTap.ring.writeStereo(mixed, FRAMES)
                BlockMath.peaks(mixed, FRAMES, outPeak)
                raise(4, outPeak[0]); raise(5, outPeak[1])

                outView.position(0); outView.put(mixed)
                outBytes.clear()
                if (out.write(outBytes, outBytes.remaining(), AudioTrack.WRITE_BLOCKING) < 0) { reason = "output track failed"; break }
                underruns = out.underrunCount - underrunBase
            }
        } catch (t: Throwable) {
            reason = "audio thread: $t"
        }
        if (running) failed = reason
    }

    /** Stops the thread and frees everything. Stop the helper first, so the pipe ends. */
    fun close() {
        running = false
        val t = thread
        runCatching { t?.join(500) }
        if (t?.isAlive == true) {
            // still blocked in a read or write: closing both ends releases it
            runCatching { pipe?.close() }
            runCatching { track?.pause(); track?.flush() }
            runCatching { t.join(1000) }
        }
        val stuck = t?.isAlive == true
        thread = null
        runCatching { pipe?.close() }; pipe = null
        if (!stuck) {
            runCatching { track?.release() }; track = null
            if (handle != 0L) JamesDspWrapper.free(handle)
            handle = 0
        }
        applied = null
    }

    companion object {
        const val FRAMES = CaptureUserService.BLOCK_BYTES / 8
        const val SAMPLES = FRAMES * 2
        /** 12 ms. */
        const val FADE = CaptureUserService.RATE * 12 / 1000
        private const val SILENCE = 1e-5f
        /** About 1.5 s of silence pauses the output. */
        private const val GATE_BLOCKS = CaptureUserService.RATE * 3 / 2 / FRAMES
        /** Short-term RMS with a time constant of about 0.4 s. */
        private const val RMS_STEP = FRAMES / (CaptureUserService.RATE * .4f)
    }
}
