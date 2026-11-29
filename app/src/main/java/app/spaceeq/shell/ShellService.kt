package app.spaceeq.shell

import android.content.Context
import android.os.ParcelFileDescriptor
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs inside the Shizuku user-service process (shell uid). */
class ShellService() : IShellService.Stub() {
    @Suppress("unused")
    constructor(context: Context) : this()

    override fun destroy() { exitProcess(0) }

    override fun uid(): Int = android.os.Process.myUid()

    override fun exec(command: String, timeoutMs: Int): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val readSide = pipe[0]
        val writeSide = pipe[1]
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { out ->
                var code = -1
                try {
                    val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
                    p.outputStream.close()
                    val copier = Thread { runCatching { p.inputStream.copyTo(out, 64 * 1024) } }
                    copier.start()
                    if (!p.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)) {
                        p.destroyForcibly()
                        out.write("\n__TIMEOUT__\n".toByteArray())
                    }
                    copier.join(1000)
                    code = runCatching { p.exitValue() }.getOrDefault(-1)
                } catch (t: Throwable) {
                    out.write("\n__ERR__:$t\n".toByteArray())
                }
                out.write("\n__EXIT__:$code\n".toByteArray())
            }
        }.start()
        return readSide
    }
}
