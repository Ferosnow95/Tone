package app.spaceeq.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.capture.CaptureController
import app.spaceeq.capture.Convolvers
import app.spaceeq.core.CROSSFEED_MODES
import app.spaceeq.core.CaptureFx
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.Switches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun setSwitch(f: (Switches) -> Switches) = Engine.updateProfile { it.copy(switches = f(it.switches)) }
private fun setFx(f: (CaptureFx) -> CaptureFx) = Engine.updateProfile { it.copy(capture = f(it.capture)) }

/** Effects that exist only in the capture engine. */
@Composable
fun CaptureOnlyCard() {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by Engine.profile.collectAsState()
    val players by Engine.players.collectAsState()
    val app by Engine.currentApp.collectAsState()
    val capture by CaptureController.state.collectAsState()
    val current = players.firstOrNull { it.pkg == app }
    val blocked = current?.takeIf { it.engine != EngineKind.CAPTURE }
    val enabled = blocked == null
    val sw = profile.switches
    val fx = profile.capture
    var imports by remember { mutableStateOf(0) }
    var importFailed by remember { mutableStateOf(false) }
    val files = remember(imports) { Convolvers.list(ctx) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val id = withContext(Dispatchers.IO) { Convolvers.import(ctx, uri) }
            importFailed = id == null
            if (id != null) { imports++; setFx { it.copy(convolverFile = id) } }
        }
    }
    Card {
        H2("Capture only")
        if (blocked != null) Text(capture.fallbacks[blocked.pkg]?.let { "${blocked.label} is on system effects: $it" } ?: "${blocked.label} is on the system engine, which has none of these.", color = a.muted, fontSize = 13.sp)
        Column(Modifier.alpha(if (enabled) 1f else .45f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HeaderSwitch("Crossfeed", sw.crossfeed, { on -> if (enabled) setSwitch { it.copy(crossfeed = on) } })
            if (sw.crossfeed) ChipFlow { CROSSFEED_MODES.forEachIndexed { i, name -> PresetChip(name, fx.crossfeedMode == i) { if (enabled) setFx { it.copy(crossfeedMode = i) } } } }
            HeaderSwitch("Stereo widening", sw.widen, { on -> if (enabled) setSwitch { it.copy(widen = on) } })
            if (sw.widen) LabeledSlider("Width", fx.widen / 100f, "${fx.widen}%", { v -> if (enabled) setFx { it.copy(widen = (v * 100).roundToInt()) } })
            HeaderSwitch("Convolver", sw.convolver, { on -> if (enabled) setSwitch { it.copy(convolver = on) } }, if (fx.convolverFile.isEmpty()) "Choose an impulse response" else null)
            if (sw.convolver) {
                ChipFlow { files.forEach { id -> PresetChip(Convolvers.label(id), fx.convolverFile == id) { if (enabled) setFx { it.copy(convolverFile = id) } } } }
                Text("Import a wav, flac or irs file", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(enabled = enabled, role = Role.Button) { picker.launch(arrayOf("*/*")) }.padding(vertical = 4.dp))
                if (importFailed) Text("That file could not be imported.", color = Accents.WARNING.primary, fontSize = 12.sp)
                capture.note?.let { Text("Convolver: $it", color = Accents.WARNING.primary, fontSize = 12.sp) }
            }
            if (!sw.space) Text("Held off by the Space switch", color = a.muted, fontSize = 12.sp)
        }
    }
}
