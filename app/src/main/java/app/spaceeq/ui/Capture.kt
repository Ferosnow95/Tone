package app.spaceeq.ui

import android.net.Uri
import app.spaceeq.core.AppChoice
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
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

/** Where an impulse response is listed; its own group for imported files. */
fun convolverGroup(id: String): String = when {
    id.startsWith("user:") -> "My files"
    "Church" in id -> "Rooms"
    "Surround" in id || "Crossfeed" in id -> "Surround"
    else -> "Utility"
}

private val GROUP_ORDER = listOf("Rooms", "Surround", "Utility", "My files")

/** Crossfeed, widening and the convolver: effects that exist only in the capture engine. */
@Composable
private fun CaptureCards(enabled: Boolean) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by Engine.profile.collectAsState()
    val capture by CaptureController.state.collectAsState()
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
    fun line(text: String) = if (!enabled) "Needs capture" else if (!sw.space) "Held off by the Space switch" else text
    EffectCard("crossfeed", "Crossfeed", line(CROSSFEED_MODES.getOrElse(fx.crossfeedMode) { "" }), sw.crossfeed, { on -> setSwitch { it.copy(crossfeed = on) } },
        dimmed = !sw.crossfeedOn, available = enabled) {
        SelectField("Mode", CROSSFEED_MODES.mapIndexed { i, n -> SelectItem("$i", n) }, "${fx.crossfeedMode}", { k -> setFx { it.copy(crossfeedMode = k.toInt()) } })
    }
    EffectCard("widen", "Stereo widening", line("Width ${fx.widen}%"), sw.widen, { on -> setSwitch { it.copy(widen = on) } }, dimmed = !sw.widenOn, available = enabled) {
        LabeledSlider("Width", fx.widen / 100f, "${fx.widen}%", { v -> setFx { it.copy(widen = (v * 100).roundToInt()) } })
    }
    EffectCard("convolver", "Convolver", line(if (fx.convolverFile.isEmpty()) "Choose an impulse response" else Convolvers.label(fx.convolverFile)),
        sw.convolver, { on -> setSwitch { it.copy(convolver = on) } }, dimmed = !sw.convolverOn, available = enabled) {
        SelectField(
            "Impulse response",
            files.map { SelectItem(it, Convolvers.label(it), convolverGroup(it), deletable = it.startsWith("user:")) }.sortedBy { GROUP_ORDER.indexOf(it.group) },
            fx.convolverFile.ifEmpty { null }, { id -> setFx { it.copy(convolverFile = id) } }, placeholder = "Choose a file",
            actionLabel = "Import", onAction = { picker.launch(arrayOf("*/*")) },
            onDelete = { id ->
                Convolvers.delete(ctx, id); imports++
                if (fx.convolverFile == id) setFx { it.copy(convolverFile = "") }
            },
        )
        Text("Import takes wav, flac and irs files.", color = a.muted, fontSize = 12.sp)
        if (importFailed) Text("That file could not be imported.", color = Accents.WARNING.primary, fontSize = 12.sp)
        capture.note?.let { Text("Convolver: $it", color = Accents.WARNING.primary, fontSize = 12.sp) }
    }
}

/** The capture-only cards; while the current app is on system effects they are gathered under one heading that says why. */
@Composable
fun CaptureEffects() {
    val a = LocalAccent.current
    val players by Engine.players.collectAsState()
    val app by Engine.currentApp.collectAsState()
    val capture by CaptureController.state.collectAsState()
    val blocked = players.firstOrNull { it.pkg == app }?.takeIf { it.engine != EngineKind.CAPTURE }
    if (blocked != null) {
        val failed = capture.fallbacks[blocked.pkg]
        Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            H2("Needs capture")
            Text(failed?.let { "${blocked.label} fell back: $it" } ?: "${blocked.label} uses system effects, which have none of these.", color = a.muted, fontSize = 13.sp)
            ChipFlow {
                if (failed != null) PresetChip("Retry", false) { CaptureController.retry(blocked.pkg) }
                else PresetChip("Switch ${blocked.label} to Capture", false) { Engine.setAppChoice(blocked.pkg, AppChoice.CAPTURE) }
            }
        }
    }
    CaptureCards(blocked == null)
}
