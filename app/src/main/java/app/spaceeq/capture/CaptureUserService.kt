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
import kotlin.system.exitProcess

/**
 * Runs in its own Shizuku process: uid 2000 (shell), or 0 where Shizuku itself runs as root. Registers a loopback audio policy that matches only the given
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

    private val death = IBinder.DeathRecipient {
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
                if (Build.VERSION.SDK_INT >= 31) AttributionSource.Builder(SHELL_UID).setPackageName("com.android.shell").build()
                else super.getAttributionSource()
        }
        shellCtx = wrapped
        return wrapped
    }

    @SuppressLint("PrivateApi", "MissingPermission")
    private fun open(uids: IntArray): Session? {
        val ctx = shellContext()
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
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
        val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)

        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val pb = policyBuilderClass.getConstructor(Context::class.java).newInstance(ctx)
        policyBuilderClass.getMethod("addMix", mixClass).invoke(pb, mix)
        val policy = policyBuilderClass.getMethod("build").invoke(pb)!!

        val rc = AudioManager::class.java.getMethod("registerAudioPolicy", policyClass).invoke(am, policy) as Int
        if (rc != 0) { lastError = "registerAudioPolicy returned $rc"; Log.e(TAG, "helper uid ${Process.myUid()}: $lastError"); return null }

        var record: AudioRecord? = null
        try {
            val address = mixClass.getMethod("getRegistration").invoke(mix) as String
            val ab = AudioAttributes.Builder()
            AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", int).invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX)
            AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java).invoke(ab, "addr=$address")
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val rb = AudioRecord.Builder().setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO)).setBufferSizeInBytes(maxOf(BLOCK_BYTES * 2, min))
            if (Build.VERSION.SDK_INT >= 31) rb.setContext(ctx)
            AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java).invoke(rb, ab.build())
            record = rb.build()
            check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord state ${record.state}" }
            val pipe = ParcelFileDescriptor.createPipe()
            if (Build.VERSION.SDK_INT >= 30) runCatching { Os.fcntlInt(pipe[1].fileDescriptor, F_SETPIPE_SZ, PIPE_BYTES) }
                .onFailure { Log.w(TAG, "pipe size not capped: ${it.message}") }
            readEnd = pipe[0]
            return Session(record, policy, am, pipe[1])
        } catch (t: Throwable) {
            runCatching { record?.release() }
            unregister(am, policy)
            throw t
        }
    }

    private var readEnd: ParcelFileDescriptor? = null

    private fun format(mask: Int) = AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()

    private fun pump(s: Session) {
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
    private fun start(uids: IntArray, token: IBinder): ParcelFileDescriptor? {
        stop()
        lastError = ""
        if (uids.isEmpty()) { lastError = "no apps to capture"; return null }
        Log.i(TAG, "starting capture, helper uid ${Process.myUid()}")
        return try {
            token.linkToDeath(death, 0)
            client = token
            val s = open(uids) ?: run { lastError = "helper uid ${Process.myUid()}: $lastError"; return null }
            session = s
            s.thread = Thread({ pump(s) }, "tone-capture").also { it.start() }
            Thread({ watch(s) }, "tone-capture-watch").apply { isDaemon = true }.start()
            readEnd.also { readEnd = null }
        } catch (t: Throwable) {
            lastError = "helper uid ${Process.myUid()}: ${t.cause ?: t}"
            Log.e(TAG, "capture start failed, helper uid ${Process.myUid()}", t)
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
        if (code == TX_DESTROY) {
            // sent by the Shizuku server itself, or by Tone
            if (getCallingUid() != Process.myUid() && !callerAllowed()) throw SecurityException("caller not allowed")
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
        val pfd = start(uids, data.readStrongBinder())
        reply!!.writeNoException()
        if (pfd != null) {
            reply.writeInt(1)
            pfd.writeToParcel(reply, 0)
            reply.writeInt(Process.myUid())
            runCatching { pfd.close() }
        } else {
            reply.writeInt(0)
            reply.writeString(lastError)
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
        private const val SHELL_UID = 2000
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
