package app.spaceeq.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.spaceeq.core.Perms
import app.spaceeq.core.Shell
import app.spaceeq.core.ShizukuState
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(requestNotifications: () -> Unit, onDone: () -> Unit) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizuku by Shell.state.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    @Suppress("UNUSED_EXPRESSION") tick
    val shizukuOk = shizuku == ShizukuState.READY
    val grantOk = Perms.has(ctx, "android.permission.DUMP") && Perms.has(ctx, "android.permission.RECORD_AUDIO")
    val notifOk = Perms.has(ctx, "android.permission.POST_NOTIFICATIONS")

    Column(Modifier.fillMaxSize().background(a.bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Set up Space EQ", color = a.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Four quick steps. Shizuku lets the app read the audio state and grant itself permissions.", color = a.muted, fontSize = 14.sp)
        Step("1  Shizuku permission", when (shizuku) {
            ShizukuState.READY -> "Connected"
            ShizukuState.NO_PERMISSION, ShizukuState.BINDING -> "Shizuku is running. Allow Space EQ to use it."
            ShizukuState.NOT_RUNNING -> "Shizuku is not running. Start it, then come back."
        }, shizukuOk) {
            if (!shizukuOk) {
                if (shizuku == ShizukuState.NOT_RUNNING) Button({ launch(ctx, "moe.shizuku.privileged.api") }, colors = btn()) { Text("Open Shizuku") }
                else Button({ Shell.requestPermission() }, colors = btn()) { Text("Allow") }
            }
        }
        Step("2  Self-grant permissions", "Grants DUMP and microphone (needed for the visualizer) to this app.", grantOk) {
            if (!grantOk) Button({ scope.launch { Perms.selfGrant(ctx); tick++ } }, enabled = shizukuOk, colors = btn()) { Text("Grant") }
        }
        Step("3  Notifications", "Shows the Space controls while audio is processed.", notifOk) {
            if (!notifOk) Button({ requestNotifications() }, colors = btn()) { Text("Allow notifications") }
        }
        Step("4  Spotify: Device broadcast status", "In Spotify, open Settings, then Playback, and turn on Device broadcast status. It lets Space EQ see Spotify's audio session right away. Optional: Space EQ also finds it by polling.", null) {
            OutlinedButton({ launch(ctx, "com.spotify.music") }) { Text("Open Spotify", color = a.primary) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onDone, enabled = shizukuOk && notifOk, colors = btn()) { Text("Continue") }
            OutlinedButton(onDone) { Text("Skip for now", color = a.muted) }
        }
    }
}

@Composable
private fun btn() = ButtonDefaults.buttonColors(containerColor = LocalAccent.current.primary, contentColor = LocalAccent.current.onPrimary)

@Composable
private fun Step(title: String, body: String, done: Boolean?, action: @Composable () -> Unit) {
    val a = LocalAccent.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(a.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = a.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (done == true) Text("Done", color = a.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(body, color = a.muted, fontSize = 13.sp)
        action()
    }
}

private fun launch(ctx: Context, pkg: String) {
    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
