package app.spaceeq.ui

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.HeroShapes
import app.spaceeq.core.UiSettings
import kotlin.math.roundToInt

private val MOTION = listOf("Subtle", "Normal", "Lively")

/** Appearance, shape motion and per-app switches. Opened from the gear on Home. */
@Composable
fun SettingsScreen(onClose: () -> Unit) {
    val a = LocalAccent.current
    val ui by Engine.ui.collectAsState()
    BackHandler(onBack = onClose)
    val back = remember { FocusRequester() }
    val pad = padInUse()
    LaunchedEffect(pad) { if (pad) runCatching { back.requestFocus() } }
    Box(Modifier.fillMaxSize().background(a.bg).statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.focusRequester(back).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
                    SvgIcon("M15 5l-7 7 7 7", a.text, size = 24.dp)
                }
                Text("Settings", color = a.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Card {
                    H2("Hero shape")
                    HeroShapeChips(ui.hero)
                    Label("Motion intensity")
                    Segmented(MOTION, ui.motion, { v -> Engine.setUi { it.copy(motion = v) } })
                    LabeledSlider("Motion speed", ui.speed - .5f, "%.1fx".format(ui.speed), { v -> Engine.setUi { it.copy(speed = ((.5f + v) * 10).roundToInt() / 10f) } }, steps = 9)
                    LabeledSlider("Shape size", (ui.size - .6f) / .4f, "${(ui.size * 100).roundToInt()}%", { v -> Engine.setUi { it.copy(size = ((.6f + .4f * v) * 20).roundToInt() / 20f) } }, steps = 7)
                    HeaderSwitch("Reduce motion", ui.reduceMotion, { v -> Engine.setUi { it.copy(reduceMotion = v) } }, "The shape stays still; the touch dial still works")
                }
                GraphSettingsCard()
                Card {
                    H2("Theme")
                    HeaderSwitch("Match playing app", ui.matchApp, { v -> Engine.setUi { it.copy(matchApp = v) } }, "Colours follow the app that is playing")
                    Label(if (ui.matchApp) "Fallback when no app colour is found" else "Colours")
                    ChipFlow { UiSettings.THEMES.forEach { id -> ThemeSwatch(id, ui.theme == id) { Engine.setUi { it.copy(theme = id) } } } }
                }
                AppsCard()
            }
        }
    }
}

@Composable
private fun Label(t: String) = Text(t, color = LocalAccent.current.muted, fontSize = 13.sp)

@Composable
private fun ThemeSwatch(id: String, sel: Boolean, onClick: () -> Unit) {
    val a = LocalAccent.current
    val ctx = LocalContext.current
    val acc = remember(id) { if (id == "system") Accents.systemAccent(ctx) ?: Accents.NEUTRAL else Accents.theme(id) }
    val name = Accents.THEME_NAMES[id] ?: id
    val label = if (id == "system") "System (Material You)" else name
    Row(
        Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).border(1.dp, if (sel) a.primary else a.outline, RoundedCornerShape(22.dp))
            .background(if (sel) a.container else Color.Transparent).clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = sel; contentDescription = "$label theme" }.padding(start = 8.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(acc.bg).border(1.dp, a.outline, CircleShape)) {
            Box(Modifier.align(Alignment.Center).size(16.dp).clip(CircleShape).background(acc.primary))
        }
        Text(label, color = a.text, fontSize = 14.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
    }
}

@Composable
fun HeroShapeChips(selected: Int) = ChipFlow { HeroShapes.NAMES.forEachIndexed { i, n -> PresetChip(n, selected == i) { Engine.setUi { it.copy(hero = i) } } } }

/** Spectrum behind or over the graph; shown on the Tone screen and in Settings. */
@Composable
fun GraphSettingsCard() {
    val ui by Engine.ui.collectAsState()
    Card {
        H2("Graph")
        ChipFlow { UiSettings.SPECTRUM_STYLES.forEachIndexed { i, n -> PresetChip(n, ui.spectrumStyle == i) { Engine.setUi { it.copy(spectrumStyle = i) } } } }
        ChipFlow {
            PresetChip("Behind", !ui.spectrumOver) { Engine.setUi { it.copy(spectrumOver = false) } }
            PresetChip("Over", ui.spectrumOver) { Engine.setUi { it.copy(spectrumOver = true) } }
        }
        LabeledSlider("Speed", (ui.spectrumSpeed - 1) / 9f, "${ui.spectrumSpeed}", { v -> Engine.setUi { it.copy(spectrumSpeed = 1 + (v * 9).roundToInt()) } }, steps = 8)
        ChipFlow { PresetChip("Peak hold", ui.peakHold) { Engine.setUi { it.copy(peakHold = !it.peakHold) } } }
    }
}
