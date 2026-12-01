package app.spaceeq.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import android.os.Build
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** True on the unfolded inner screen: window width in the Medium size class or wider (600 dp and up). */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun isTwoPane(): Boolean {
    val act = LocalContext.current as? android.app.Activity ?: return false
    val sc = calculateWindowSizeClass(act)
    return sc.widthSizeClass != WindowWidthSizeClass.Compact && sc.heightSizeClass != WindowHeightSizeClass.Compact
}

private val TABS = listOf("Home" to Icons24.HOME, "Space" to Icons24.SPACE, "Tone" to Icons24.TONE, "Pipeline" to Icons24.PIPELINE)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpaceEqRoot(requestNotifications: () -> Unit, startTab: Int, fixSignal: Int) {
    val ctx = LocalContext.current
    val app by Engine.currentApp.collectAsState()
    val conflicts by Engine.conflicts.collectAsState()
    val route by Engine.route.collectAsState()
    val players by Engine.players.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val ui by Engine.ui.collectAsState()
    val base = remember(ui.theme) { if (ui.theme == "system") Accents.systemAccent(ctx) ?: Accents.NEUTRAL else Accents.theme(ui.theme) }
    val matched = if (enabled && ui.matchApp && app != null) Accents.forPackage(ctx, app).takeUnless { Accents.isNeutral(it) } else null
    val target = matched ?: base
    var settings by rememberSaveable { mutableStateOf(false) }
    val a = animateAccent(target)
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var setup by remember { mutableStateOf(!Engine.prefs.setupDone) }
    LaunchedEffect(fixSignal) { if (fixSignal > 0) { tab = 3; Engine.reattach() } }
    val scheme = darkColorScheme(
        primary = a.primary, onPrimary = a.onPrimary, primaryContainer = a.container, onPrimaryContainer = a.text,
        secondary = a.primary, onSecondary = a.onPrimary, secondaryContainer = a.container, onSecondaryContainer = a.text,
        background = a.bg, onBackground = a.text, surface = a.surface, onSurface = a.text, surfaceVariant = a.surfaceHigh, onSurfaceVariant = a.muted,
        surfaceContainer = a.surface, surfaceContainerHigh = a.surfaceHigh, surfaceContainerHighest = a.surfaceHigh, outline = a.outline, outlineVariant = a.outline,
    )
    val label = players.firstOrNull { it.pkg == app }?.label
    val chip = "${if (enabled) label ?: "Idle" else "Off"} · ${route.name}"

    val wide = isTwoPane()
    val dockOn = (if (wide) (if (tab == 0) 2 else tab) else tab).let { it == 1 || it == 2 }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = remember { toneTypography() }) {
        CompositionLocalProvider(LocalDockExtra provides (if (dockOn) DOCK_CURVE_HEIGHT else 0.dp), LocalAccent provides a, LocalOpenSettings provides { settings = true }, LocalTextStyle provides LocalTextStyle.current.merge(TextStyle(fontFamily = GoogleSansFlex))) {
            if (setup) {
                SetupScreen(requestNotifications) { Engine.prefs.setupDone = true; setup = false }
            } else {
                val layer = rememberGraphicsLayer()
                Box(Modifier.fillMaxSize().background(a.bg)) {
                    Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.statusBarsPadding()) {
                        if (wide) {
                            // unfolded: the dial stays on the left, the active screen (Space, Tone or Pipeline) fills the right
                            val right = if (tab == 0) 2 else tab
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(.42f).fillMaxHeight()) { HomeScreen({ tab = it }, chip, pane = true) }
                                Box(Modifier.weight(.58f).fillMaxHeight()) {
                                    Crossfade(right, label = "pane") { t -> when (t) { 1 -> SpaceScreen(null); 2 -> ToneScreen(null); else -> PipelineScreen(null) } }
                                }
                            }
                        } else Crossfade(tab, label = "tab") { t ->
                            when (t) {
                                0 -> HomeScreen({ tab = it }, chip)
                                1 -> SpaceScreen(chip)
                                2 -> ToneScreen(chip)
                                else -> PipelineScreen(chip)
                            }
                        }
                    }
                    if (wide) {
                        val right = if (tab == 0) 2 else tab
                        Box(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxSize()) {
                                Spacer(Modifier.weight(.42f))
                                Box(Modifier.weight(.58f).fillMaxHeight()) {
                                    if (right == 3) PipelineFab(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 98.dp))
                                    FloatingNav(right, { tab = it }, layer, Modifier.align(Alignment.BottomCenter), listOf(1, 2, 3), dockOn)
                                }
                            }
                        }
                    } else {
                        if (tab == 3) PipelineFab(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 98.dp))
                        FloatingNav(tab, { tab = it }, layer, Modifier.align(Alignment.BottomCenter), dock = dockOn)
                    }
                    androidx.compose.animation.AnimatedVisibility(settings, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 8 }, exit = androidx.compose.animation.fadeOut()) {
                        SettingsScreen { settings = false }
                    }
                }
            }
        }
    }
}

/** Semi-transparent pill that blurs whatever scrolls behind it (RenderEffect blur on API 31+, a plain scrim before that). */
@Composable
private fun FloatingNav(tab: Int, onTab: (Int) -> Unit, backdrop: GraphicsLayer, modifier: Modifier, shown: List<Int> = TABS.indices.toList(), dock: Boolean = false) {
    val a = LocalAccent.current
    val shape = RoundedCornerShape(34.dp)
    var pos by remember { mutableStateOf(Offset.Zero) }
    // the pill grows upward with a spring while the live curve is docked in it
    val extra by androidx.compose.animation.core.animateDpAsState(if (dock) DOCK_CURVE_HEIGHT else 0.dp,
        androidx.compose.animation.core.spring(dampingRatio = .82f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow), label = "dock")
    Box(
        modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 18.dp).widthIn(max = 520.dp).fillMaxWidth().height(68.dp + extra)
            .onGloballyPositioned { pos = it.positionInRoot() }
            .clip(shape).border(1.dp, Color.White.copy(alpha = .09f), shape),
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { if (Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(44f, 44f, TileMode.Clamp) }
                .drawBehind {
                    translate(-pos.x, -pos.y) { drawLayer(backdrop) }
                    drawRect(a.surface.copy(alpha = if (Build.VERSION.SDK_INT >= 31) .55f else .9f))
                },
        )
        if (extra > 4.dp) DockCurve(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(DOCK_CURVE_HEIGHT).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp)
            .graphicsLayer { alpha = (extra / DOCK_CURVE_HEIGHT).coerceIn(0f, 1f) })
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(68.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
            TABS.forEachIndexed { i, (name, icon) ->
                if (i !in shown) return@forEachIndexed
                val sel = i == tab
                Column(
                    Modifier.height(52.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(26.dp)).background(if (sel) Color.White.copy(alpha = .08f) else Color.Transparent)
                        .clickable(role = Role.Tab) { onTab(i) }.semantics { selected = sel }.padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    SvgIcon(icon, if (sel) a.primary else a.muted)
                    Text(name, color = if (sel) a.text else a.muted, fontSize = 11.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}
