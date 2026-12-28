package app.spaceeq.capture

import android.system.Os

/**
 * Turns a root thread into a shell one. Under root the audio server refuses the capture record, so the helper
 * takes the identity it has when Shizuku is started over adb. Bionic changes only the calling thread, and binder
 * reports the uid of the process's main thread, so this runs there first and again on every thread that does work.
 */
object RootDrop {
    const val SHELL = 2000
    /** The shell's supplementary groups; 1007 (log) is what lets the helper read the audio log lines. */
    private val GROUPS = intArrayOf(1004, 1007, 1011, 1015, 1028, 3001, 3002, 3003, 3006, 3009, 3011)

    /** Null when the thread is not root afterwards, else what went wrong. */
    fun drop(): String? {
        if (Os.getuid() != 0) return null
        // best effort, and only possible while still root
        runCatching { Class.forName("android.system.Os").getMethod("setgroups", IntArray::class.java).invoke(null, GROUPS) }
        return try {
            Os.setgid(SHELL)
            Os.setuid(SHELL)
            if (Os.getuid() == 0) "setuid had no effect" else null
        } catch (t: Throwable) { "setuid failed: $t" }
    }
}
