/*
 * Derived from ShizukuSubmixClient in TarnDSP / RootlessJamesDSP, GPL-3.0.
 */
package app.spaceeq.capture

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import app.spaceeq.core.Shell
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Binds [CaptureUserService] and talks to it. All calls block; use them off the main thread. */
class CaptureClient(private val ctx: Context, private val onDied: () -> Unit) {
    @Volatile private var remote: IBinder? = null
    @Volatile private var latch: CountDownLatch? = null
    private val token = Binder()
    var lastError = ""; private set
    /** What each attempt said and what the audio stack logged, after a failed start. */
    var lastDetail = ""; private set
    /** The helper's uids, as it reported them with the last successful start. */
    var helper = ""; private set

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service?.takeIf { it.pingBinder() }
            latch?.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName?) { remote = null; onDied() }
    }

    private val args by lazy {
        @Suppress("DEPRECATION")
        val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
        Shizuku.UserServiceArgs(ComponentName(ctx.packageName, CaptureUserService::class.java.name))
            .daemon(false).processNameSuffix("capture").debuggable(false).version(version)
    }

    private fun connect(): Boolean {
        if (remote?.isBinderAlive == true) return true
        if (!Shell.ready) { lastError = "Shizuku is not ready"; return false }
        val l = CountDownLatch(1)
        latch = l
        return try {
            Shizuku.bindUserService(args, connection)
            (l.await(5, TimeUnit.SECONDS) && remote != null).also { if (!it) lastError = "capture helper did not start (Shizuku uid ${runCatching { Shizuku.getUid() }.getOrDefault(-1)})" }
        } catch (t: Throwable) {
            lastError = "bind failed: $t"; false
        } finally { latch = null }
    }

    private inline fun <T> transact(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T? {
        val b = remote?.takeIf { it.isBinderAlive } ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(CaptureUserService.DESCRIPTOR)
            write(data)
            b.transact(code, data, reply, 0)
            reply.readException()
            read(reply)
        } catch (t: Throwable) {
            lastError = t.toString(); null
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    /** The read end of the audio pipe, or null with [lastError] set. */
    fun start(uids: IntArray): ParcelFileDescriptor? {
        lastDetail = ""
        if (!connect()) return null
        val prefs = ctx.getSharedPreferences("capture", Context.MODE_PRIVATE)
        return transact(CaptureUserService.TX_START, { it.writeIntArray(uids); it.writeStrongBinder(token); it.writeInt(prefs.getInt("way", -1)) }) { r ->
            if (r.readInt() != 0) ParcelFileDescriptor.CREATOR.createFromParcel(r).also {
                helper = r.readString().orEmpty()
                prefs.edit().putInt("way", r.readInt()).apply()
            }
            else { lastError = r.readString() ?: "capture refused"; lastDetail = r.readString().orEmpty(); null }
        }
    }

    /** Returns once the helper has unregistered the policy, or immediately when it is gone. */
    fun stop() { transact(CaptureUserService.TX_STOP, {}) { } }

    fun unbind() {
        stop()
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        remote = null
    }
}
