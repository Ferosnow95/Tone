package app.spaceeq.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import app.spaceeq.core.DeviceChoice
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.HeroShapes
import app.spaceeq.core.UiSettings
import kotlin.math.roundToInt

private val MOTION = listOf("Subtle", "Normal", "Lively")

private enum class Page(val title: String, val sub: String) {
    APPEARANCE("Appearance", "Graph, hero shape and colours"),
    APPS("Apps", "Which engine each app uses"),
    OUTPUTS("Saved outputs", "Corrections remembered per output"),
    ABOUT("About and diagnostics", "Version, event log, self-check"),
}

/** Four groups, each on a page of its own. */
@Composable
fun SettingsScreen(onClose: () -> Unit) {
    val a = LocalAccent.current
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val leave = { if (page == null) onClose() else page = null }
    BackHandler(onBack = leave)
    val back = remember { FocusRequester() }
    val pad = padInUse()
    LaunchedEffect(pad, page) { if (pad) runCatching { back.requestFocus() } }
    Box(Modifier.fillMaxSize().background(a.bg).statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).clickable(enabled = false) {}) {
        key(page) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ScreenBar(page?.title ?: "Settings", back, leave)
                Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        null -> Page.entries.forEach { p -> Entry(p) { page = p } }
                        Page.APPEARANCE -> Appearance()
                        Page.APPS -> AppsCard()
                        Page.OUTPUTS -> SavedOutputs()
                        Page.ABOUT -> About()
                    }
                }
            }
        }
    }
}

@Composable
private fun Entry(p: Page, onClick: () -> Unit) {
    val a = LocalAccent.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(a.surface).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            H2(p.title)
            Text(p.sub, color = a.muted, fontSize = 13.sp)
        }
        SvgIcon("M9 5l7 7-7 7", a.muted, size = 20.dp)
    }
}

@Composable
private fun Appearance() {
    val ui by Engine.ui.collectAsState()
    GraphSettingsCard()
    Card {
        H2("Hero shape")
        SelectField("Shape", HeroShapes.NAMES.mapIndexed { i, n -> SelectItem("$i", n) }, "${ui.hero}", { k -> Engine.setUi { it.copy(hero = k.toInt()) } })
        Label("Motion intensity")
        Segmented(MOTION, ui.motion, { v -> Engine.setUi { it.copy(motion = v) } })
        LabeledSlider("Motion speed", ui.speed - .5f, "%.1fx".format(ui.speed), { v -> Engine.setUi { it.copy(speed = ((.5f + v) * 10).roundToInt() / 10f) } }, steps = 9)
        LabeledSlider("Shape size", (ui.size - .6f) / .4f, "${(ui.size * 100).roundToInt()}%", { v -> Engine.setUi { it.copy(size = ((.6f + .4f * v) * 20).roundToInt() / 20f) } }, steps = 7)
        HeaderSwitch("Reduce motion", ui.reduceMotion, { v -> Engine.setUi { it.copy(reduceMotion = v) } }, "The shape stays still; the touch dial still works")
    }
    Card {
        H2("Theme")
        HeaderSwitch("Match playing app", ui.matchApp, { v -> Engine.setUi { it.copy(matchApp = v) } }, "Colours follow the app that is playing")
        SelectField(
            if (ui.matchApp) "Fallback when no app colour is found" else "Colours",
            UiSettings.THEMES.map { SelectItem(it, if (it == "system") "System (Material You)" else Accents.THEME_NAMES[it] ?: it) },
            ui.theme, { id -> Engine.setUi { it.copy(theme = id) } },
        )
    }
}

@Composable
private fun About() {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    val debug = rememberDebugState()
    Card {
        H2("Tone $version")
        Text("Free software under the GPL-3.0. The native engine is libjamesdsp by James Fung, with work from RootlessJamesDSP and TarnDSP; correction profiles come from AutoEq.", color = a.muted, fontSize = 13.sp)
    }
    Card {
        H2("Diagnostics")
        Text("Share the diagnostics file, read the event log, turn on verbose logging or run the self-check.", color = a.muted, fontSize = 13.sp)
        Box {
            ChipFlow { PresetChip("Open diagnostics", false) { debug.menu = true } }
            DebugMenu(debug)
        }
    }
}

/** Every output with a saved correction: change its profile or forget it. */
@Composable
private fun SavedOutputs() {
    val a = LocalAccent.current
    val auto by Engine.autoEqSaved.collectAsState()
    val ddc by Engine.ddcSaved.collectAsState()
    val route by Engine.route.collectAsState()
    var change by remember { mutableStateOf<DeviceChoice?>(null) }
    Card {
        val keys = (auto.keys + ddc.keys).toList()
        if (keys.isEmpty()) Text("Nothing saved yet. A profile picked on the Tone screen is remembered for that output.", color = a.muted, fontSize = 13.sp)
        keys.forEach { key ->
            val eq = auto[key]
            val d = ddc[key]
            val name = eq?.deviceName ?: d?.deviceName ?: key
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(a.surfaceHigh).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (key == route.key) "$name · connected" else name, color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                eq?.let { Text("AutoEQ: ${it.profile.label} · ${it.profile.source}", color = a.muted, fontSize = 12.sp) }
                d?.let { Text("DDC: ${it.data.name}", color = a.muted, fontSize = 12.sp) }
                ChipFlow {
                    if (eq != null) PresetChip("Change", false) { change = DeviceChoice(key, name, "") }
                    PresetChip("Forget", false) { if (eq != null) Engine.assignAutoEq(null, key, name); if (d != null) Engine.forgetDdc(key) }
                }
            }
        }
    }
    change?.let { d -> AutoEqPicker(d) { change = null } }
}

@Composable
private fun Label(t: String) = Text(t, color = LocalAccent.current.muted, fontSize = 13.sp)

/** The graph's look. */
@Composable
fun GraphSettingsCard() {
    val ui by Engine.ui.collectAsState()
    Card {
        H2("Graph")
        Label("Spectrum style")
        Segmented(UiSettings.SPECTRUM_STYLES, ui.spectrumStyle, { i -> Engine.setUi { it.copy(spectrumStyle = i) } })
        Label("Spectrum layer")
        Segmented(listOf("Behind", "Over"), if (ui.spectrumOver) 1 else 0, { i -> Engine.setUi { it.copy(spectrumOver = i == 1) } })
        LabeledSlider("Speed", (ui.spectrumSpeed - 1) / 9f, "${ui.spectrumSpeed}", { v -> Engine.setUi { it.copy(spectrumSpeed = 1 + (v * 9).roundToInt()) } }, steps = 8)
        HeaderSwitch("Peak hold", ui.peakHold, { on -> Engine.setUi { it.copy(peakHold = on) } })
    }
}
