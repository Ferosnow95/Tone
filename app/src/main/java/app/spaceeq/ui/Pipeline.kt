package app.spaceeq.ui

import app.spaceeq.core.Layouts
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.spaceeq.core.Engine
import app.spaceeq.core.PlayerRow
import app.spaceeq.core.PlayerState
import app.spaceeq.core.ReassertLog
import app.spaceeq.core.Toggle
import java.io.File

@Composable
fun PipelineScreen(chip: String?, scroll: androidx.compose.foundation.ScrollState = rememberScrollState(), header: Boolean = true) {
    val a = LocalAccent.current
    val players by Engine.players.collectAsState()
    val profile by Engine.profile.collectAsState()
    val out by Engine.output.collectAsState()
    val sam by Engine.samsung.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val s = profile.space; val t = profile.tone
    val auto by Engine.autoEq.collectAsState()
    val ddcNow by Engine.ddc.collectAsState()
    val on = enabled
    val capture by app.spaceeq.capture.CaptureController.state.collectAsState()
    val currentApp by Engine.currentApp.collectAsState()
    val captured = players.firstOrNull { it.pkg == currentApp }?.engine == app.spaceeq.core.EngineKind.CAPTURE
    val toneOn = profile.switches.tone
    val stages = listOf(
        "AutoEQ" to (on && auto != null && profile.isEffective(Toggle.AUTOEQ)),
        "DDC" to (on && ddcNow != null && profile.isEffective(Toggle.DDC)),
        "Target" to (on && toneOn && (t.target != app.spaceeq.core.TargetCurve.OFF || t.bassTilt != 0f || t.trebleTilt != 0f)),
        "EQ" to (on && profile.isEffective(Toggle.EQ)),
        "Bass" to (on && profile.isEffective(Toggle.BASS) && t.bass > 0),
        "Balance" to (on && toneOn && t.balance != 0),
        "Dynamics" to (on && profile.isEffective(Toggle.COMP) && (t.dynamics > 0 || t.night)),
        "Night" to (on && profile.isEffective(Toggle.COMP) && t.night),
        "Dyn bass" to (on && profile.isEffective(Toggle.DYNBASS) && t.dynBass > 0),
        "Warmth" to (on && profile.isEffective(Toggle.WARMTH) && t.warmth > 0),
        "Limit" to (on && (profile.isEffective(Toggle.LIMITER) || (profile.isEffective(Toggle.COMP) && t.night))),
        "Reverb" to (on && profile.isEffective(Toggle.REVERB) && s.amount > 0 && s.controls.wet > 0f),
        "Virtual" to (on && profile.isEffective(Toggle.VIRTUALIZER) && s.virtMode != app.spaceeq.core.VirtMode.OFF && s.virtStrength * s.amount > 0f),
        "Loud" to (on && profile.isEffective(Toggle.LOUDNESS) && t.loudness > 0),
    )
    val meters by app.spaceeq.capture.CaptureController.meters.collectAsState()
    Column(Modifier.verticalScroll(scroll).padding(bottom = navClearance())) {
        if (header) ScreenHeader("Pipeline", "Where Tone sits in the audio path", null) else Box(Modifier.height(topGap()))
        FailureLine(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        Panes(left = {
            Text("Playing now", color = a.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
            if (players.isEmpty()) Node("Nothing playing", "Waiting for audio", null)
            players.forEach { p -> Node(p.label, listOfNotNull("${p.engine.label} engine", capture.fallbacks[p.pkg], p.session?.let { "Session $it" } ?: "no session yet", p.sampleRate?.let { "%.1f kHz".format(it / 1000f) }).joinToString(" · "), p) }
            AppsCard()
        }, right = {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(a.container).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tone chain", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(if (captured) "capture engine" else "insert · priority max", color = a.text.copy(alpha = .75f), fontSize = 12.sp)
                }
                stages.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (n, st) ->
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (st) a.primary else a.bg.copy(alpha = .45f)).padding(vertical = 10.dp, horizontal = 2.dp), contentAlignment = Alignment.Center) {
                                Text(n, color = if (st) a.onPrimary else a.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
                Text(if (captured) "Order: preamp and balance, graphic EQ with every layer summed in, convolver, crossfeed, widening, loudness, native limiter; then dynamics, reverb and virtualizer on Tone's output." else "Order: EQ layers (AutoEQ, DDC, target, EQ, bass) in pre-EQ, then compressor bands (dynamics, night, dynamic bass), warmth in post-EQ, limiter.", color = a.text.copy(alpha = .75f), fontSize = 11.sp)
            }
            meters?.let { Node("Capture output", "Limiter ${Fmt.db1(it.reductionDb)} · Underruns ${it.underruns}", null) }
            sam.line()?.let {
                Connector()
                Node("Samsung processing", it, null)
            }
            Connector()
            Node(
                "${out.mixerRate?.let { "%.0f kHz".format(it / 1000f) } ?: "Mixer"} → ${out.route.kind.replaceFirstChar { c -> c.uppercase() }}",
                listOfNotNull(out.route.name, out.codec).joinToString(" · "), null,
            )
        })
    }
}

@Composable
private fun Connector() {
    Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(3.dp).height(16.dp).clip(RoundedCornerShape(2.dp)).background(LocalAccent.current.outline)) }
}

@Composable
private fun Node(title: String, sub: String, p: PlayerRow?) {
    val a = LocalAccent.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(a.surfaceHigh).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = a.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = a.muted, fontSize = 12.sp)
        }
        if (p != null) {
            val (txt, bg, fg) = when (p.state) {
                PlayerState.PROCESSED -> Triple("Processed", a.container, a.primary)
                PlayerState.WAITING -> Triple("Waiting", a.surface, a.muted)
                PlayerState.BLOCKED -> Triple("Blocked by ${p.blockedBy?.substringAfterLast('.') ?: "another app"}", Accents.WARNING.container, Accents.WARNING.primary)
                PlayerState.OFF -> Triple("Off", a.surface, a.muted)
            }
            Text(txt, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/** Scan / re-attach button. Turns into a warning with a menu while another app holds the effects. Long press opens the event log. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PipelineFab(modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val conflicts by Engine.conflicts.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf(false) }
    val c = conflicts.firstOrNull()
    val warn = c != null
    val bg = if (warn) Accents.WARNING.primary else a.container
    val fg = if (warn) Accents.WARNING.onPrimary else a.primary
    Box(modifier) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(bg)
                .combinedClickable(role = Role.Button, onLongClick = { log = true }, onClick = { if (warn) menu = true else Engine.reattach() })
                .semantics { contentDescription = if (warn) "Conflict: ${c?.holderPkg}. Open options" else "Scan and re-attach. Long press for the event log." },
            contentAlignment = Alignment.Center,
        ) { SvgIcon(if (warn) Icons24.WARNING else Icons24.REFRESH, fg, size = 24.dp) }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Re-attach") }, onClick = { menu = false; Engine.reattach() })
            c?.holderPkg?.takeIf { it.contains('.') }?.let { pkg ->
                DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Open app info of ${pkg.substringAfterLast('.')}") }, onClick = {
                    menu = false
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
            }
            DropdownMenuItem(modifier = Modifier.focusBorder(), text = { Text("Event log") }, onClick = { menu = false; log = true })
        }
    }
    if (log) LogSheet { log = false }
}

fun exportLog(ctx: Context) {
    val f = File(ctx.cacheDir, "logs").also { it.mkdirs() }.resolve("space-eq-log.txt")
    f.writeText(ReassertLog.export())
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogSheet(onClose: () -> Unit) {
    // the list gives way on a low window, so the buttons above it stay reachable
    val listHeight = (LocalConfiguration.current.screenHeightDp - 160).coerceIn(160, 420).dp
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val entries by ReassertLog.entries.collectAsState()
    ModalBottomSheet(onDismissRequest = onClose, containerColor = a.surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Event log · ${entries.size}", color = a.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton({ exportLog(ctx) }) { Text("Export", color = a.primary) }
                TextButton({ ReassertLog.clear() }) { Text("Clear", color = a.primary) }
            }
            LazyColumn(Modifier.fillMaxWidth().height(listHeight), reverseLayout = true) {
                items(entries.asReversed()) { e ->
                    Text(e.line(), color = if (e.kind in setOf("watchdog", "backoff", "error")) Accents.WARNING.primary else a.muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
        Box(Modifier.matchParentSize()) { FocusRing() }
        }
    }
}

/** Pipeline as a screen of its own, over the tabs: opened from the engine chip or the overflow menu. */
@Composable
fun PipelineOverlay(onClose: () -> Unit) {
    val a = LocalAccent.current
    androidx.activity.compose.BackHandler(onBack = onClose)
    val back = remember { FocusRequester() }
    val pad = padInUse()
    LaunchedEffect(pad) { if (pad) runCatching { back.requestFocus() } }
    BoxWithConstraints(Modifier.fillMaxSize().background(a.bg).statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).clickable(enabled = false) {}) {
        CompositionLocalProvider(LocalLayout provides Layouts.of(maxWidth.value, maxHeight.value), LocalNavClearance provides 92.dp) {
            Column(Modifier.fillMaxSize()) {
                ScreenBar("Pipeline", back, onClose)
                Box(Modifier.weight(1f)) { PipelineScreen(null, header = false) }
            }
            PipelineFab(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 20.dp))
        }
    }
}

/** Back button and title of a full screen. */
@Composable
fun ScreenBar(title: String, back: FocusRequester, onClose: () -> Unit) {
    val a = LocalAccent.current
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.focusRequester(back).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
            SvgIcon("M15 5l-7 7 7 7", a.text, size = 24.dp)
        }
        Text(title, color = a.text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
    }
}
