/*
 * Derived from ShizukuSubmixUserService in TarnDSP / RootlessJamesDSP, GPL-3.0.
 */
package app.spaceeq.capture

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.annotation.Keep
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs in its own Shizuku process as the shell (uid 2000); where Shizuku runs as root it gives that up first. Registers a loopback audio policy that matches only the given
 * app uids and pipes their audio (48 kHz float stereo) to Tone. There is deliberately no global submix
 * fallback: capturing everything would include Tone's own output and feed back.
 */
@Keep
class CaptureUserService() : Binder() {
    @Suppress("unused")
    constructor(context: Context) : this()

    private class Session(val record: AudioRecord, val policy: Any, val am: AudioManager, val writeFd: ParcelFileDescriptor) {
        @Volatile var running = true
        /** Uptime when the write in progress started, 0 when none is. */
        @Volatile var writingSince = 0L
        var thread: Thread? = null
        private var released = false

        /** Unregisters the policy first, so the apps are audible again whatever else fails. */
        @Synchronized fun release() {
            if (released) return
            released = true
            running = false
            unregister(am, policy)
            runCatching { record.stop() }
            runCatching { writeFd.close() }
        }
    }

    private var session: Session? = null
    private var client: IBinder? = null
    private var shellCtx: Context? = null
    @Volatile private var lastError = ""
    @Volatile private var lastDetail = ""
    /** The way of recording that worked, sent back so the next start tries it first. */
    @Volatile private var method = -1

    /** Who Shizuku started us as; its server keeps calling with this uid. */
    private val launchUid = Os.getuid()
    private var dropError: String? = null

    init {
        // the constructor runs before any audio class or binder call of ours
        if (launchUid == 0) dropError = dropMainThread()
        Log.i(TAG, "helper started as uid $launchUid, now ${Os.getuid()}${dropError?.let { " ($it)" } ?: ""}")
    }

    /** Binder reports the main thread's uid, so that is the one that has to change. */
    private fun dropMainThread(): String? {
        if (Process.myTid() == Process.myPid()) return RootDrop.drop()
        val looper = Looper.getMainLooper() ?: return "no main looper"
        var error: String? = "the main thread did not answer"
        val done = CountDownLatch(1)
        Handler(looper).post { error = RootDrop.drop(); done.countDown() }
        done.await(1, TimeUnit.SECONDS)
        return error
    }

    private fun who() = "helper uid $launchUid" + (if (launchUid == 0) " -> ${Os.getuid()}" else "") + (dropError?.let { " ($it)" } ?: "")

    private val death = IBinder.DeathRecipient {
        RootDrop.drop()
        Log.w(TAG, "client died, releasing capture")
        stop()
        exitProcess(0)
    }

    /**
     * The identity the audio calls are made under is always the shell package with the shell's uid. The two
     * have to belong together, or the record is refused; a root process is allowed to name them as well.
     */
    @SuppressLint("PrivateApi")
    private fun shellContext(): Context {
        shellCtx?.let { return it }
        if (Looper.getMainLooper() == null) runCatching { @Suppress("DEPRECATION") Looper.prepareMainLooper() }
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
        val system = at.getMethod("getSystemContext").invoke(thread) as Context
        val wrapped = object : ContextWrapper(system.createPackageContext("com.android.shell", 0)) {
            override fun getPackageName() = "com.android.shell"
            override fun getOpPackageName() = "com.android.shell"
            override fun getAttributionSource(): AttributionSource =
                if (Build.VERSION.SDK_INT >= 31) AttributionSource.Builder(RootDrop.SHELL).setPackageName("com.android.shell").build()
                else super.getAttributionSource()
        }
        shellCtx = wrapped
        return wrapped
    }

    /** The mix that loops the listed apps back to us, and a policy that holds it. */
    private class Loopback(val policy: Any, val mix: Any, val mixClass: Class<*>, val policyClass: Class<*>)

    @SuppressLint("PrivateApi")
    private fun loopback(ctx: Context, uids: IntArray): Loopback {
        val int = Int::class.javaPrimitiveType

        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val rule = ruleBuilderClass.getConstructor().newInstance()
        val addRule = ruleBuilderClass.getMethod("addRule", AudioAttributes::class.java, int)
        val addMixRule = ruleBuilderClass.getMethod("addMixRule", int, Any::class.java)
        val matchUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val matchUid = ruleClass.getField("RULE_MATCH_UID").getInt(null)
        for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN))
            addRule.invoke(rule, AudioAttributes.Builder().setUsage(u).build(), matchUsage)
        for (uid in uids) addMixRule.invoke(rule, matchUid, Integer.valueOf(uid))
        val mixingRule = ruleBuilderClass.getMethod("build").invoke(rule)

        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(mixingRule)
        mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format(AudioFormat.CHANNEL_OUT_STEREO))
        mixBuilderClass.getMethod("setRouteFlags", int).invoke(mixBuilder, mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
        val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)!!

        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val pb = policyBuilderClass.getConstructor(Context::class.java).newInstance(ctx)
        policyBuilderClass.getMethod("addMix", mixClass).invoke(pb, mix)
        return Loopback(policyBuilderClass.getMethod("build").invoke(pb)!!, mix, mixClass, policyClass)
    }

    /** Registers a fresh policy and records from it in one of the three ways; a failure leaves nothing registered. */
    @SuppressLint("PrivateApi", "MissingPermission", "DiscouragedPrivateApi")
    private fun attempt(way: Int, ctx: Context, am: AudioManager, uids: IntArray): Session {
        val l = loopback(ctx, uids)
        val rc = if (way == WAY_STATIC) AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", l.policyClass).also { it.isAccessible = true }.invoke(null, l.policy) as Int
        else AudioManager::class.java.getMethod("registerAudioPolicy", l.policyClass).invoke(am, l.policy) as Int
        check(rc == 0) { "registerAudioPolicy returned $rc" }
        var record: AudioRecord? = null
        try {
            record = if (way == WAY_BUILDER) builtRecord(ctx, l)
            else l.policyClass.getMethod("createAudioRecordSink", l.mixClass).invoke(l.policy, l.mix) as AudioRecord?
            val r = checkNotNull(record) { "no AudioRecord" }
            check(r.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord state ${r.state}" }
            val pipe = ParcelFileDescriptor.createPipe()
            if (Build.VERSION.SDK_INT >= 30) runCatching { Os.fcntlInt(pipe[1].fileDescriptor, F_SETPIPE_SZ, PIPE_BYTES) }
                .onFailure { Log.w(TAG, "pipe size not capped: ${it.message}") }
            readEnd = pipe[0]
            return Session(r, l.policy, am, pipe[1])
        } catch (t: Throwable) {
            runCatching { record?.release() }
            unregister(am, l.policy)
            throw t
        }
    }

    @SuppressLint("PrivateApi", "MissingPermission")
    private fun builtRecord(ctx: Context, l: Loopback): AudioRecord {
        val address = l.mixClass.getMethod("getRegistration").invoke(l.mix) as String
        val ab = AudioAttributes.Builder()
        AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType).invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX)
        AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java).invoke(ab, "addr=$address")
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val rb = AudioRecord.Builder().setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO)).setBufferSizeInBytes(maxOf(BLOCK_BYTES * 2, min))
        if (Build.VERSION.SDK_INT >= 31) rb.setContext(ctx)
        AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java).invoke(rb, ab.build())
        return rb.build()
    }

    /** Tries each way in turn, [preferred] first; null with [lastError] and [lastDetail] set when none records. */
    private fun open(uids: IntArray, preferred: Int): Session? {
        val ctx = shellContext()
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val failures = ArrayList<String>()
        for (way in CaptureDiag.attemptOrder(preferred, WAYS.size)) {
            try {
                val s = attempt(way, ctx, am, uids)
                method = way
                Log.i(TAG, "${who()}: recording through ${WAYS[way]}")
                return s
            } catch (t: Throwable) {
                val why = (t.cause ?: t).let { "${it.javaClass.simpleName}: ${it.message}" }
                failures += "${WAYS[way]}: $why"
                Log.e(TAG, "${who()}: ${WAYS[way]} failed", t)
            }
        }
        lastError = "recording refused by the system"
        lastDetail = (listOf(who()) + failures + audioLog()).joinToString("\n")
        return null
    }

    /** What the audio stack logged about the refusal; the shell may read the log. */
    private fun audioLog(): List<String> = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "600", "-v", "threadtime").redirectErrorStream(true).start()
        val lines = p.inputStream.bufferedReader().use { it.readLines() }
        p.destroy()
        CaptureDiag.pickLines(lines)
    }.getOrElse { listOf("logcat unavailable: ${it.message}") }

    private var readEnd: ParcelFileDescriptor? = null

    private fun format(mask: Int) = AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()

    private fun pump(s: Session) {
        RootDrop.drop()
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val buf = ByteBuffer.allocateDirect(BLOCK_BYTES).order(ByteOrder.nativeOrder())
        val out = FileOutputStream(s.writeFd.fileDescriptor).channel
        try {
            s.record.startRecording()
            while (s.running) {
                buf.clear()
                val n = s.record.read(buf, BLOCK_BYTES, AudioRecord.READ_BLOCKING)
                if (n < 0) { Log.w(TAG, "record read $n"); break }
                if (n == 0) { Thread.sleep(5); continue }
                buf.position(0).limit(n)
                s.writingSince = SystemClock.uptimeMillis()
                while (buf.hasRemaining() && s.running) if (out.write(buf) <= 0) break
                s.writingSince = 0
            }
        } catch (t: Throwable) {
            Log.i(TAG, "capture ended: ${t.message}")
        } finally {
            s.release()
            runCatching { s.record.release() }
        }
    }

    /** A reader that stopped reading must not leave the captured apps muted. */
    private fun watch(s: Session) {
        RootDrop.drop()
        while (s.running) {
            Thread.sleep(500)
            val since = s.writingSince
            if (since != 0L && SystemClock.uptimeMillis() - since > STALL_MS) {
                Log.w(TAG, "pipe stalled, releasing capture")
                s.release()
            }
        }
    }

    @Synchronized
    private fun start(uids: IntArray, token: IBinder, preferred: Int): ParcelFileDescriptor? {
        stop()
        lastError = ""; lastDetail = ""
        if (uids.isEmpty()) { lastError = "no apps to capture"; return null }
        Log.i(TAG, "starting capture, ${who()}")
        return try {
            token.linkToDeath(death, 0)
            client = token
            val s = open(uids, preferred) ?: return null
            session = s
            s.thread = Thread({ pump(s) }, "tone-capture").also { it.start() }
            Thread({ watch(s) }, "tone-capture-watch").apply { isDaemon = true }.start()
            readEnd.also { readEnd = null }
        } catch (t: Throwable) {
            lastError = (t.cause ?: t).toString()
            lastDetail = (listOf(who()) + audioLog()).joinToString("\n")
            Log.e(TAG, "capture start failed, ${who()}", t)
            stop()
            null
        }
    }

    @Synchronized
    private fun stop() {
        client?.let { runCatching { it.unlinkToDeath(death, 0) } }
        client = null
        val s = session ?: return
        session = null
        s.release()
        s.thread?.interrupt()
        runCatching { s.thread?.join(600) }
    }

    /** Only the installed Tone package may call; with no way to check, the call is refused. */
    private fun callerAllowed(): Boolean {
        val uid = getCallingUid()
        val token = clearCallingIdentity()
        return try { shellContext().packageManager.getApplicationInfo(HOST_PACKAGE, 0).uid == uid }
        catch (t: Throwable) { Log.w(TAG, "cannot verify caller: ${t.message}"); false }
        finally { restoreCallingIdentity(token) }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // binder threads were started as whoever started the process
        if (launchUid == 0) RootDrop.drop()
        if (code == TX_DESTROY) {
            // sent by the Shizuku server itself, or by Tone
            if (getCallingUid() != launchUid && getCallingUid() != Process.myUid() && !callerAllowed()) throw SecurityException("caller not allowed")
            stop()
            exitProcess(0)
        }
        if (code != TX_START && code != TX_STOP) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(DESCRIPTOR)
        if (!callerAllowed()) throw SecurityException("caller not allowed")
        if (code == TX_STOP) {
            stop()
            reply?.writeNoException()
            return true
        }
        val uids = data.createIntArray()?.filter { it >= Process.FIRST_APPLICATION_UID }?.distinct()?.toIntArray() ?: IntArray(0)
        val pfd = start(uids, data.readStrongBinder(), data.readInt())
        reply!!.writeNoException()
        if (pfd != null) {
            reply.writeInt(1)
            pfd.writeToParcel(reply, 0)
            reply.writeString(who())
            reply.writeInt(method)
            runCatching { pfd.close() }
        } else {
            reply.writeInt(0)
            reply.writeString(lastError)
            reply.writeString(lastDetail)
        }
        return true
    }

    companion object {
        private const val TAG = "ToneCapture"
        const val DESCRIPTOR = "app.spaceeq.capture.CaptureUserService"
        const val HOST_PACKAGE = "app.spaceeq"
        const val TX_START = FIRST_CALL_TRANSACTION
        const val TX_STOP = FIRST_CALL_TRANSACTION + 1
        const val TX_DESTROY = 16777115
        const val RATE = 48_000
        private const val WAY_BUILDER = 0
        private const val WAY_STATIC = 2
        private val WAYS = listOf("AudioRecord.Builder", "createAudioRecordSink", "registerAudioPolicyStatic + createAudioRecordSink")
        const val BLOCK_BYTES = 2048 * 4
        const val PIPE_BYTES = BLOCK_BYTES * 2
        private const val F_SETPIPE_SZ = 1031
        private const val STALL_MS = 3000L

        @SuppressLint("PrivateApi")
        private fun unregister(am: AudioManager, policy: Any) {
            runCatching {
                AudioManager::class.java.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy")).invoke(am, policy)
            }.onFailure { Log.w(TAG, "unregisterAudioPolicy: ${it.message}") }
        }
    }
}
