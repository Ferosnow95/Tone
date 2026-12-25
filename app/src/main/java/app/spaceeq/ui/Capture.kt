package app.spaceeq.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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

/** Hold to hear the original. */
@Composable
fun CompareButton() {
    val a = LocalAccent.current
    var held by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { Engine.setCompare(false) } }
    Box(
        Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp))
            .background(if (held) a.container else a.surfaceHigh)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    held = true; Engine.setCompare(true)
                    try { tryAwaitRelease() } finally { held = false; Engine.setCompare(false) }
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(if (held) "Original" else "Hold to compare", color = a.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun MeterCard() {
    val a = LocalAccent.current
    val meters by CaptureController.meters.collectAsState()
    val profile by Engine.profile.collectAsState()
    val m = meters ?: return
    val trim = profile.capture.trimDb
    Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        Card {
            for (ch in 0..1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (ch == 0) "L" else "R", color = a.muted, fontSize = 12.sp, modifier = Modifier.width(10.dp))
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    fun x(db: Float) = ((db + 48f) / 54f).coerceIn(0f, 1f) * size.width
                    val third = size.height / 3f
                    // input, before limiter, output
                    listOf(m.input[ch] to a.muted, m.beforeLimiter[ch] to a.primary.copy(alpha = .55f), m.output[ch] to a.primary).forEachIndexed { i, (db, c) ->
                        drawRect(c, Offset(0f, i * third), Size(x(db), third - 1f))
                    }
                    drawRect(a.text, Offset(x(m.hold[ch]) - 1f, 0f), Size(2f, size.height))
                    drawRect(a.outline, Offset(x(0f), 0f), Size(1f, size.height))
                }
                Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(if (m.clip[ch]) Color(0xFFFF5449) else a.surfaceHigh))
            }
            Text("In · before limiter · out    Limiter ${Fmt.db1(m.reductionDb)}    Underruns ${m.underruns}", color = a.muted, fontSize = 11.sp)
            if (m.excessDb > 0f) Text("Lower preamp by ${"%.1f".format(m.excessDb + .1f)} dB", color = a.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(role = Role.Button) {
                    setFx { it.copy(trimDb = (it.trimDb - m.excessDb - .1f).coerceAtLeast(-30f)) }
                    CaptureController.resetMeters()
                }.padding(vertical = 4.dp))
            if (trim < 0f) Text("Preamp trim ${Fmt.db1(trim)} · reset", color = a.muted, fontSize = 12.sp,
                modifier = Modifier.clickable(role = Role.Button) { setFx { it.copy(trimDb = 0f) } }.padding(vertical = 4.dp))
        }
    }
}
