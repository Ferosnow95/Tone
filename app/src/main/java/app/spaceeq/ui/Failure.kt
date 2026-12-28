package app.spaceeq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.capture.CaptureController
import app.spaceeq.core.Engine

/** Why capture is not running for the current app, or null. */
@Composable
fun captureFailure(): Pair<String, String>? {
    val capture by CaptureController.state.collectAsState()
    val app by Engine.currentApp.collectAsState()
    val pkg = app ?: return null
    return capture.fallbacks[pkg]?.let { pkg to it }
}

/** One line with the reason and a Retry button; nothing while capture is fine. */
@Composable
fun FailureLine(modifier: Modifier = Modifier) {
    val (pkg, reason) = captureFailure() ?: return
    val w = Accents.WARNING
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(w.container).padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SvgIcon(Icons24.WARNING, w.primary, size = 18.dp)
        Text(reason.replaceFirstChar { it.uppercase() }, color = w.primary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { CaptureController.retry(pkg) }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text("Retry", color = w.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
