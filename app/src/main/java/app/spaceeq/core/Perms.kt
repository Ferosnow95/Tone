package app.spaceeq.core

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

object Perms {
    val SELF_GRANT = listOf("android.permission.DUMP", "android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS")

    fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Grants our own runtime/development permissions through the Shizuku shell. */
    suspend fun selfGrant(ctx: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (!Shell.ready) { out["all"] = "Shizuku is not ready"; return out }
        for (p in SELF_GRANT) {
            val r = Shell.exec("pm grant ${ctx.packageName} $p 2>&1", 8000)
            out[p] = if (r.out.isBlank() && r.ok) "granted" else r.out.take(160)
        }
        return out
    }
}
