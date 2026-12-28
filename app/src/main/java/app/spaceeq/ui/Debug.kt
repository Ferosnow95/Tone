package app.spaceeq.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.core.content.FileProvider
import app.spaceeq.core.Diag
import app.spaceeq.core.DiagExport
import app.spaceeq.core.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DebugState {
    var menu by mutableStateOf(false)
    var log by mutableStateOf(false)
    var check by mutableStateOf(false)
}

@Composable fun rememberDebugState() = remember { DebugState() }

/** The hidden menu: share diagnostics, event log, verbose logging, self-check. Opened by the overflow icon or a long press on the title. */
@Composable
fun DebugMenu(st: DebugState) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val verbose by Diag.verbose.collectAsState()
    val pipeline = LocalOpenPipeline.current
    DropdownMenu(st.menu, { st.menu = false }) {
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Pipeline") }, onClick = { st.menu = false; pipeline() })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Share diagnostics") }, onClick = {
            st.menu = false
            Toast.makeText(ctx, "Collecting diagnostics…", Toast.LENGTH_SHORT).show()
            scope.launch {
                val f = runCatching { withContext(Dispatchers.IO) { DiagExport.build(ctx) } }.getOrNull()
                if (f == null) Toast.makeText(ctx, "Could not build the diagnostics file", Toast.LENGTH_LONG).show()
                else {
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Event log") }, onClick = { st.menu = false; st.log = true })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Verbose logging: ${if (verbose) "on" else "off"}") }, onClick = { Engine.setVerbose(!verbose) })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Re-probe device capabilities") }, onClick = { st.menu = false; Engine.reprobe() })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Release ALL effects (hard reset)") }, onClick = { st.menu = false; Engine.hardReset(); Toast.makeText(ctx, "Releasing everything and rebuilding", Toast.LENGTH_SHORT).show() })
        DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Self-check") }, onClick = { st.menu = false; st.check = true })
    }
    if (st.log) LogSheet { st.log = false }
    if (st.check) SelfCheckDialog { st.check = false }
}

@Composable
fun OverflowButton(st: DebugState, modifier: Modifier = Modifier) {
    val c = LocalAccent.current.text
    Box(modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { st.menu = true }.semantics { contentDescription = "More options" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val r = 2.2.dp.toPx()
            for (i in 0..2) drawCircle(c, r, androidx.compose.ui.geometry.Offset(size.width / 2, size.height * (0.2f + 0.3f * i)))
        }
    }
}

@Composable
private fun SelfCheckDialog(onClose: () -> Unit) {
    val a = LocalAccent.current
    val scope = rememberCoroutineScope()
    val status by Diag.selfCheckStatus.collectAsState()
    val results by Diag.selfCheck.collectAsState()
    val running = status.startsWith("Running")
    AlertDialog(
        onDismissRequest = { if (!running) onClose() },
        containerColor = a.surface,
        title = { Text("Self-check", color = a.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Plays each effect at its maximum against bypass on the active session and measures the Visualizer. Needs audio playing and Processed. Results go into the diagnostics export.", color = a.muted, fontSize = 13.sp)
                Text(status.ifEmpty { "Not run yet" }, color = a.primary, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                results.forEach { r ->
                    Text("${r.effect}: ${r.deltaDb?.let { "%+.1f dB".format(it) } ?: "no signal"}${r.deltaHz?.let { ", centroid %+.0f Hz".format(it) } ?: ""}", color = a.text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton({ scope.launch { Engine.selfCheck() } }, Modifier.focusBorder(), enabled = !running) { Text(if (results.isEmpty()) "Run" else "Run again", color = a.primary) } },
        dismissButton = { TextButton(onClose, Modifier.focusBorder(), enabled = !running) { Text("Close", color = a.muted) } },
    )
}
