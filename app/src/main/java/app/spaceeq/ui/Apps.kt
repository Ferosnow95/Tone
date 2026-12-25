package app.spaceeq.ui

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.spaceeq.core.AppChoice
import app.spaceeq.core.AppPolicy
import app.spaceeq.core.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.Default) { runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))) { bmp?.let { Image(it, null, Modifier.size(36.dp)) } }
}

@Composable
private fun AppRow(pkg: String, sub: String, choices: Map<String, AppChoice>, usage: String?) {
    val a = LocalAccent.current
    val choice = choices[pkg] ?: AppChoice.AUTO
    val engine = AppPolicy.engineFor(pkg, choices, usage)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(pkg)
            Column(Modifier.weight(1f)) {
                Text(Engine.appLabel(pkg), color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text("$sub · ${engine.label}", color = a.muted, fontSize = 12.sp, maxLines = 1)
            }
        }
        val options = listOf(AppChoice.AUTO, AppChoice.CAPTURE, AppChoice.SYSTEM, AppChoice.OFF)
        val selected = if (choice == AppChoice.AUTO_ALLOWED) 0 else options.indexOf(choice)
        Segmented(options.map { it.label }, selected, { i -> if (i != selected) Engine.setAppChoice(pkg, options[i]) })
    }
}

/** Apps that have played audio since Tone started watching, plus (on request) every launchable app, each with its own switch. */
@Composable
fun AppsCard() {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val seen by Engine.seenApps.collectAsState()
    val overrides by Engine.appOverrides.collectAsState()
    var more by remember { mutableStateOf(false) }
    val installed by produceState(emptyList<String>(), more) {
        if (more) value = withContext(Dispatchers.Default) {
            runCatching {
                ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName }.distinct()
                    .filter { it != ctx.packageName }.sortedBy { Engine.appLabel(it).lowercase() }
            }.getOrDefault(emptyList())
        }
    }
    Card {
        H2("Apps")
        Text("Auto captures music apps and uses system effects for the rest. Capture needs Shizuku. Calls, messaging and notification sounds start off.", color = a.muted, fontSize = 12.sp)
        val list = seen.values.sortedByDescending { it.lastSeen }
        if (list.isEmpty()) Text("No app has played audio yet.", color = a.muted, fontSize = 13.sp)
        list.forEach { s -> AppRow(s.pkg, if (AppPolicy.isCommUsage(s.usage) || AppPolicy.isCommPackage(s.pkg)) "Communication" else "Media", overrides, s.usage) }
        Text(if (more) "Hide other apps" else "Show other installed apps", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable(role = Role.Button) { more = !more }.padding(vertical = 6.dp))
        if (more) installed.filter { it !in seen }.forEach { pkg -> AppRow(pkg, "Not seen playing", overrides, null) }
    }
}
