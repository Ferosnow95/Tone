package app.spaceeq.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.TextUnit
import app.spaceeq.core.GamepadKeys
import app.spaceeq.core.LayoutKind
import app.spaceeq.core.Layouts
import kotlinx.coroutines.delay
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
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
import app.spaceeq.core.EngineKind
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

// tab ids are fixed (the fix notification opens Pipeline by id); this is also the order shown
private val TABS = listOf(Triple(0, "Home", Icons24.HOME), Triple(2, "Tone", Icons24.TONE), Triple(1, "Space", Icons24.SPACE), Triple(3, "Pipeline", Icons24.PIPELINE))
private val NAV_HEIGHT = 68.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpaceEqRoot(requestNotifications: () -> Unit, startTab: Int, fixSignal: Int) {
    val ctx = LocalContext.current
    val app by Engine.currentApp.collectAsState()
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
    val row = players.firstOrNull { it.pkg == app }
    val chip = when {
        !enabled -> "Off"
        row == null -> "Idle · ${route.name}"
        else -> "${row.label} · ${if (row.engine == EngineKind.CAPTURE) "Capture" else "System"}"
    }

    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = remember { toneTypography() }) {
        CompositionLocalProvider(LocalAccent provides a, LocalOpenSettings provides { settings = true }, LocalTextStyle provides LocalTextStyle.current.merge(TextStyle(fontFamily = GoogleSansFlex))) {
            if (setup) {
                SetupScreen(requestNotifications) { Engine.prefs.setupDone = true; setup = false }
            } else {
                DisposableEffect(Unit) {
                    PadTabs.step = { d -> if (!settings) tab = GamepadKeys.tab(TABS.map { it.first }, tab, d) }
                    onDispose { PadTabs.step = null }
                }
                Box(Modifier.fillMaxSize().background(a.bg)) {
                    Screens(tab, { tab = it }, chip, settings)
                    androidx.compose.animation.AnimatedVisibility(settings, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 8 }, exit = androidx.compose.animation.fadeOut()) {
                        SettingsScreen { settings = false }
                    }
                    FocusRing()
                }
            }
        }
    }
}

/**
 * The three layouts, chosen by window size. Narrow: Home shows the hero and Tone and Space dock the graph in the nav
 * pill. From 600 dp wide: graph and visualizer on the left, the tab's controls on the right; when such a window is
 * also low (a landscape handheld or phone), the nav becomes a rail and nothing on the left scrolls.
 * Tab, scroll positions and the selected point live above all three, so resizing keeps them.
 */
@Composable
private fun Screens(tab: Int, onTab: (Int) -> Unit, chip: String, covered: Boolean) {
    val a = LocalAccent.current
    val scrolls = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState(), rememberScrollState())
    val selection = rememberSaveable { mutableIntStateOf(-1) }
    val layer = rememberGraphicsLayer()
    val density = LocalDensity.current
    var navHeight by remember { mutableStateOf(NAV_HEIGHT) }
    val recorded = Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.background(a.bg)
    val feed = rememberSpectrumFeed(covered)

    // where a D-pad starts, and where it returns when the focused control goes away with its tab
    val home = remember { FocusRequester() }
    var focusInside by remember { mutableStateOf(false) }
    var focusOnNav by remember { mutableStateOf(false) }
    val navFocus = Modifier.onFocusChanged { focusOnNav = it.hasFocus }
    val pad = padInUse()
    LaunchedEffect(pad, tab, covered) {
        if (!pad || covered) return@LaunchedEffect
        // after the crossfade has dropped the old tab
        delay(350)
        // on the nav it follows the selection, as after L1 or R1; elsewhere it stays where it is
        if (!focusInside || focusOnNav) runCatching { home.requestFocus() }
    }

    CompositionLocalProvider(LocalGraphSelection provides selection, LocalCovered provides covered, LocalSpectrumFeed provides feed) {
        BoxWithConstraints(
            Modifier.fillMaxSize().onFocusChanged { focusInside = it.hasFocus }
                // Settings lies over all of this; a D-pad must not wander underneath it
                .focusProperties { onEnter = { if (covered) cancelFocusChange() } }.focusGroup(),
        ) {
            val layout = Layouts.of(maxWidth.value, maxHeight.value)
            val wide = layout == LayoutKind.WIDE
            val compact = layout == LayoutKind.COMPACT
            val width = maxWidth
            val height = maxHeight
            val docked = layout == LayoutKind.FOLDED && (tab == 1 || tab == 2)
            val extra = if (docked) (navHeight - NAV_HEIGHT).coerceAtLeast(0.dp) else 0.dp
            val onHeight: (Int) -> Unit = { navHeight = with(density) { it.toDp() } }

            CompositionLocalProvider(LocalDockExtra provides extra, LocalLayout provides layout) {
                if (compact) Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    NavRail(tab, onTab, home, navFocus)
                    CompactPane(chip, Modifier.weight(.52f).fillMaxHeight())
                    Box(Modifier.weight(.48f).fillMaxHeight()) {
                        CompositionLocalProvider(LocalNavClearance provides if (tab == 3) 80.dp else 8.dp) {
                            Crossfade(tab, label = "pane") { t -> Screen(t, onTab, chip, scrolls[t], twoPane = true) }
                        }
                        if (tab == 3) PipelineFab(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp))
                    }
                } else {
                    Box(recorded.statusBarsPadding()) {
                        if (wide) Row(Modifier.fillMaxSize()) {
                            LeftPane(chip, Modifier.weight(.52f).fillMaxHeight())
                            Box(Modifier.weight(.48f).fillMaxHeight()) {
                                Crossfade(tab, label = "pane") { t -> Screen(t, onTab, chip, scrolls[t], twoPane = true) }
                            }
                        } else Crossfade(tab, label = "tab") { t -> Screen(t, onTab, chip, scrolls[t], twoPane = false) }
                    }
                    val bar: @Composable (Modifier) -> Unit = { m ->
                        Box(m) {
                            if (tab == 3) PipelineFab(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 98.dp))
                            // shorter graph when the window is short, so the controls above keep some room
                            val graph = if (docked) (height * .18f).coerceIn(88.dp, 150.dp) else null
                            FloatingNav(tab, onTab, home, layer, graph, onHeight, navFocus.align(Alignment.BottomCenter))
                        }
                    }
                    if (wide) Row(Modifier.fillMaxSize()) {
                        Spacer(Modifier.weight(.52f))
                        bar(Modifier.weight(.48f).fillMaxHeight())
                    } else bar(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun Screen(tab: Int, onTab: (Int) -> Unit, chip: String, scroll: ScrollState, twoPane: Boolean) {
    val header = !twoPane
    val shownChip = if (twoPane) null else chip
    when (tab) {
        0 -> if (twoPane) Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = topGap(), bottom = navClearance())) { HomeExtras(onTab) }
             else HomeScreen(onTab, chip, scroll)
        1 -> SpaceScreen(shownChip, scroll, header)
        2 -> ToneScreen(shownChip, scroll, header)
        else -> PipelineScreen(shownChip, scroll, header)
    }
}

/** Unfolded left side: header, the large graph with its meters, and the visualizer in the room under it. */
@Composable
private fun LeftPane(chip: String, modifier: Modifier) {
    val a = LocalAccent.current
    BoxWithConstraints(modifier) {
        val font = LocalDensity.current.fontScale
        // header, card padding, axis and readout around the graph, then the smallest useful visualizer
        val graph = (maxHeight - 56.dp - 40.dp - 100.dp * font - 190.dp).coerceIn(140.dp, 310.dp)
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeHeader(chip)
            Box(Modifier.padding(start = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(a.surface).padding(14.dp)) { GraphPanel(graph) }
            VisualizerCard(Modifier.padding(start = 16.dp).fillMaxWidth().weight(1f))
        }
    }
}

/** Low landscape left side: slim header, a graph that takes the flexible height, one button row, the visualizer strip. */
@Composable
private fun CompactPane(chip: String, modifier: Modifier) {
    val a = LocalAccent.current
    BoxWithConstraints(modifier) {
        val strip = Layouts.stripHeight(maxHeight.value, LocalDensity.current.fontScale).dp
        Column(Modifier.fillMaxSize().padding(start = 4.dp, bottom = 6.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HomeHeader(chip, slim = true)
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).background(a.surface).padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp)) {
                GraphPanel(null, Modifier.fillMaxSize())
            }
            VisualizerStrip(Modifier.fillMaxWidth().height(strip))
        }
    }
}

/** The compact layout's navigation, at the screen edge so that it covers nothing. */
@Composable
private fun NavRail(tab: Int, onTab: (Int) -> Unit, home: FocusRequester, modifier: Modifier) {
    val a = LocalAccent.current
    val shape = RoundedCornerShape(28.dp)
    val labels = LocalDensity.current.fontScale <= 1.5f
    Column(
        modifier.fillMaxHeight().padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).width(60.dp).clip(shape)
            .background(a.surface.copy(alpha = .72f)).border(1.dp, Color.White.copy(alpha = .09f), shape).focusGroup(),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        TABS.forEach { item -> NavItem(item, item.first == tab, onTab, home, labels, Modifier.width(56.dp).heightIn(min = 52.dp), 10.sp, 2.dp) }
    }
}

@Composable
private fun NavItem(item: Triple<Int, String, String>, sel: Boolean, onTab: (Int) -> Unit, home: FocusRequester, label: Boolean, modifier: Modifier, size: TextUnit, side: Dp) {
    val a = LocalAccent.current
    val (id, name, icon) = item
    Column(
        modifier.then(if (sel) Modifier.focusRequester(home) else Modifier)
            .clip(RoundedCornerShape(26.dp)).background(if (sel) Color.White.copy(alpha = .08f) else Color.Transparent)
            .clickable(role = Role.Tab) { onTab(id) }.semantics { selected = sel; if (!label) contentDescription = name }.padding(horizontal = side, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        SvgIcon(icon, if (sel) a.primary else a.muted)
        if (label) Text(name, color = if (sel) a.text else a.muted, fontSize = size, maxLines = 1, softWrap = false, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
    }
}

/** Semi-transparent pill that blurs whatever scrolls behind it (RenderEffect blur on API 31+, a plain scrim before that). */
@Composable
private fun FloatingNav(tab: Int, onTab: (Int) -> Unit, home: FocusRequester, backdrop: GraphicsLayer, graph: Dp?, onHeight: (Int) -> Unit, modifier: Modifier) {
    val a = LocalAccent.current
    val shape = RoundedCornerShape(34.dp)
    var pos by remember { mutableStateOf(Offset.Zero) }
    val still = LocalStillFrame.current != null
    val blur = Build.VERSION.SDK_INT >= 31 && !still
    Box(
        modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 18.dp).widthIn(max = 520.dp).fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .onGloballyPositioned { pos = it.positionInRoot() }
            .clip(shape).border(1.dp, Color.White.copy(alpha = .09f), shape)
            // touches on the pill must not reach, and scroll, what is underneath
            .pointerInput(Unit) {},
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { if (blur) renderEffect = BlurEffect(44f, 44f, TileMode.Clamp) }
                .drawBehind {
                    translate(-pos.x, -pos.y) { drawLayer(backdrop) }
                    drawRect(a.surface.copy(alpha = if (blur) .72f else .94f))
                },
        )
        Column(Modifier.animateContentSize(spring(dampingRatio = .82f, stiffness = Spring.StiffnessMediumLow))) {
            if (graph != null) GraphPanel(graph, Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = NAV_HEIGHT).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                TABS.forEach { item -> NavItem(item, item.first == tab, onTab, home, true, Modifier.heightIn(min = 52.dp).widthIn(min = 72.dp), 11.sp, 10.dp) }
            }
        }
    }
}
