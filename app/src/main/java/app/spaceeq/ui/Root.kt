package app.spaceeq.ui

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
                Box(Modifier.fillMaxSize().background(a.bg)) {
                    Screens(tab, { tab = it }, chip, settings)
                    androidx.compose.animation.AnimatedVisibility(settings, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 8 }, exit = androidx.compose.animation.fadeOut()) {
                        SettingsScreen { settings = false }
                    }
                }
            }
        }
    }
}

/**
 * The two layouts. From 600 dp wide (the unfolded screen, or a phone in landscape) the graph and hero stay on the left
 * and the tab's controls are on the right; narrower, Home shows the hero and Tone and Space dock the graph in the nav.
 * Tab, scroll positions and the selected point live above both, so folding keeps them.
 */
@Composable
private fun Screens(tab: Int, onTab: (Int) -> Unit, chip: String, covered: Boolean) {
    val a = LocalAccent.current
    val scrolls = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState(), rememberScrollState())
    val leftScroll = rememberScrollState()
    val selection = rememberSaveable { mutableIntStateOf(-1) }
    val layer = rememberGraphicsLayer()
    val density = LocalDensity.current
    var navHeight by remember { mutableStateOf(NAV_HEIGHT) }
    val recorded = Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.background(a.bg)

    CompositionLocalProvider(LocalGraphSelection provides selection, LocalCovered provides covered) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val width = maxWidth
            val height = maxHeight
            val docked = !wide && (tab == 1 || tab == 2)
            val extra = if (docked) (navHeight - NAV_HEIGHT).coerceAtLeast(0.dp) else 0.dp
            val onHeight: (Int) -> Unit = { navHeight = with(density) { it.toDp() } }

            CompositionLocalProvider(LocalDockExtra provides extra) {
                Box(recorded.statusBarsPadding()) {
                    if (wide) Row(Modifier.fillMaxSize()) {
                        LeftPane(chip, leftScroll, width * .52f, Modifier.weight(.52f).fillMaxHeight())
                        Box(Modifier.weight(.48f).fillMaxHeight()) {
                            Crossfade(tab, label = "pane") { t -> Screen(t, onTab, chip, scrolls[t], wide = true) }
                        }
                    } else Crossfade(tab, label = "tab") { t -> Screen(t, onTab, chip, scrolls[t], wide = false) }
                }
            }
            val bar: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    if (tab == 3) PipelineFab(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 98.dp))
                    // shorter graph when the window is short, so the controls above keep some room
                    val graph = if (docked) (height * .18f).coerceIn(88.dp, 150.dp) else null
                    FloatingNav(tab, onTab, layer, graph, onHeight, Modifier.align(Alignment.BottomCenter))
                }
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                Spacer(Modifier.weight(.52f))
                bar(Modifier.weight(.48f).fillMaxHeight())
            } else bar(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Screen(tab: Int, onTab: (Int) -> Unit, chip: String, scroll: ScrollState, wide: Boolean) {
    val header = !wide
    val shownChip = if (wide) null else chip
    when (tab) {
        0 -> if (wide) Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 18.dp, bottom = navClearance())) { HomeExtras(onTab) }
             else HomeScreen(onTab, chip, scroll)
        1 -> SpaceScreen(shownChip, scroll, header)
        2 -> ToneScreen(shownChip, scroll, header)
        else -> PipelineScreen(shownChip, scroll, header)
    }
}

/** Unfolded left side: header, the large graph with its meters, then the hero. Scrolls if the window is too short. */
@Composable
private fun LeftPane(chip: String, scroll: ScrollState, paneWidth: Dp, modifier: Modifier) {
    val a = LocalAccent.current
    BoxWithConstraints(modifier) {
        val sideBySide = paneWidth >= 380.dp
        val dial = minOf(250.dp, paneWidth * (if (sideBySide) .52f else .8f), maxHeight * .34f).coerceAtLeast(150.dp)
        val font = LocalDensity.current.fontScale
        // header, card padding, axis and readout around the graph
        val chrome = 56.dp + 40.dp + (64.dp + (if (paneWidth < 448.dp) 30.dp else 0.dp)) * font
        val graph = (maxHeight - chrome - dial - (if (sideBySide) 0.dp else 130.dp)).coerceIn(140.dp, 300.dp)
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeHeader(chip)
            Box(Modifier.padding(start = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(a.surface).padding(14.dp)) { GraphPanel(graph) }
            Hero(dial, sideBySide, Modifier.padding(start = 16.dp, top = 4.dp))
        }
    }
}

/** Semi-transparent pill that blurs whatever scrolls behind it (RenderEffect blur on API 31+, a plain scrim before that). */
@Composable
private fun FloatingNav(tab: Int, onTab: (Int) -> Unit, backdrop: GraphicsLayer, graph: Dp?, onHeight: (Int) -> Unit, modifier: Modifier) {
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
                TABS.forEach { (id, name, icon) ->
                    val sel = id == tab
                    Column(
                        Modifier.heightIn(min = 52.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(26.dp)).background(if (sel) Color.White.copy(alpha = .08f) else Color.Transparent)
                            .clickable(role = Role.Tab) { onTab(id) }.semantics { selected = sel }.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        SvgIcon(icon, if (sel) a.primary else a.muted)
                        Text(name, color = if (sel) a.text else a.muted, fontSize = 11.sp, maxLines = 1, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}
