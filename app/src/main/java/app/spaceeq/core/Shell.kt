package app.spaceeq.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import app.spaceeq.shell.IShellService
import app.spaceeq.shell.ShellService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_RUNNING, NO_PERMISSION, BINDING, READY }

data class ShellResult(val out: String, val exit: Int) { val ok get() = exit == 0 }

/** Runs commands as the shell uid through a Shizuku user service. */
object Shell {
    val state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    @Volatile private var service: IShellService? = null
    private var appCtx: Context? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IShellService.Stub.asInterface(binder)
            state.value = ShizukuState.READY
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null; refresh() }
    }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; state.value = ShizukuState.NOT_RUNNING }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    fun refresh() {
        val ctx = appCtx ?: return
        if (!Shizuku.pingBinder()) { state.value = ShizukuState.NOT_RUNNING; return }
        if (Shizuku.isPreV11() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            state.value = ShizukuState.NO_PERMISSION; return
        }
        if (service != null) { state.value = ShizukuState.READY; return }
        state.value = ShizukuState.BINDING
        runCatching {
            val args = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, ShellService::class.java.name))
                .daemon(false).processNameSuffix("shell").debuggable(false).version(1)
            Shizuku.bindUserService(args, conn)
        }.onFailure { state.value = ShizukuState.NO_PERMISSION }
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(4242)
    }

    val ready get() = service != null

    suspend fun exec(cmd: String, timeoutMs: Int = 15000): ShellResult = withContext(Dispatchers.IO) {
        val s = service ?: return@withContext ShellResult("shizuku not ready", -1)
        try {
            val pfd = s.exec(cmd, timeoutMs)
            val text = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
            val m = Regex("""__EXIT__:(-?\d+)\s*$""").find(text)
            ShellResult(text.substring(0, m?.range?.first ?: text.length).trimEnd('\n'), m?.groupValues?.get(1)?.toInt() ?: -1)
        } catch (t: Throwable) { ShellResult("shizuku exec failed: $t", -1) }
    }
}
