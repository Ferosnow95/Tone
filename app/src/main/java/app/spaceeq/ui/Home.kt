package app.spaceeq.ui

import androidx.compose.foundation.background
import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusable
import app.spaceeq.core.VizMath
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import app.spaceeq.core.EngineKind
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.Engine
import app.spaceeq.core.EqMath
import app.spaceeq.core.PlayerState
import app.spaceeq.core.Profile
import app.spaceeq.core.ReverbMath
import app.spaceeq.core.SPACE_PRESETS
import app.spaceeq.core.VirtMode
import app.spaceeq.core.Toggle
import androidx.compose.ui.draw.alpha

object Fmt {
    fun sec(ms: Int) = "%.1f s".format(ms / 1000f)
    fun db(v: Float) = (if (v > 0) "+" else if (v < 0) "−" else "") + "%.0f dB".format(kotlin.math.abs(v))
    fun db1(v: Float) = (if (v > 0) "+" else if (v < 0) "−" else "") + "%.1f dB".format(kotlin.math.abs(v))
    fun pct(f: Float) = "${(f * 100).toInt()}%"
}

/** Name of the room (or applied style) and the amount, as shown by the hero. */
private fun heroTitle(p: Profile) = "${p.styleLabel ?: p.space.room.label} · ${p.space.amount}%"

/** Room and amount, the output with its codec, and a warning or waiting note when there is one. */
class SpaceSummary(val title: String, val output: String, val status: String?, val conflict: Boolean, val processing: Boolean)

@Composable
fun spaceSummary(): SpaceSummary {
    val profile by Engine.profile.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val players by Engine.players.collectAsState()
    val conflicts by Engine.conflicts.collectAsState()
    val playing by Engine.playing.collectAsState()
    val out by Engine.output.collectAsState()
    val route by Engine.route.collectAsState()
    val current by Engine.currentApp.collectAsState()
    val processed = players.firstOrNull { it.state == PlayerState.PROCESSED }
    val conflict = conflicts.firstOrNull()
    val video = players.firstOrNull { it.pkg == current }?.let { it.engine == EngineKind.SYSTEM && "youtube" in it.pkg } == true
    val output = listOfNotNull(route.name, if (video) "in sync with video" else out.codec).joinToString(" · ")
    val status = when {
        !enabled -> null
        conflict != null -> "Blocked by ${conflict.holderPkg.substringAfterLast('.')}"
        processed != null -> null
        playing -> "Attaching…"
        else -> "Waiting for audio"
    }
    return SpaceSummary(heroTitle(profile), output, status, conflict != null, processed != null)
}

/** The master on/off button. */
@Composable
fun PowerPill(modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val enabled by Engine.enabled.collectAsState()
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 64.dp).clip(RoundedCornerShape(24.dp)).background(if (enabled) a.primary else a.surfaceHigh)
            .clickable(role = Role.Switch) { Engine.setEnabled(!enabled) }.semantics { stateDescription = if (enabled) "On" else "Off"; contentDescription = "Tone" }
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (enabled) "On" else "Off", color = if (enabled) a.onPrimary else a.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/** The hero with its title, output line and on/off button, for the folded Home. */
@Composable
fun Hero(dial: Dp, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val ui by Engine.ui.collectAsState()
    val s = spaceSummary()
    fun setAmount(v: Int) = Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = v)) }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HeroDial(dial, profile.space.amount, s.title, ui, enabled, s.processing, ::setAmount,
            Modifier.padAdjust({ setAmount(VizMath.step(Engine.profile.value.space.amount, it)) }, Engine::endGesture).focusable())
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.title, color = a.text, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(s.output, color = a.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
            if (s.status != null) Text(s.status, color = if (s.conflict) Accents.WARNING.primary else a.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
            PowerPill(Modifier.padding(top = 8.dp))
        }
    }
}

/** The Space presets and the three effect tiles with their on/off (long press). */
@Composable
fun HomeExtras(onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    val profile by Engine.profile.collectAsState()
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ChipFlow { SPACE_PRESETS.forEach { p -> PresetChip(p.label, profile.space.presetId == p.id) { Engine.updateProfile { it.copy(space = it.space.withPreset(p)) } } } }
        Tiles(profile, Modifier.fillMaxWidth(), onOpen)
    }
}

/** Folded Home: the large hero, then presets and tiles below the fold. */
@Composable
fun HomeScreen(onOpen: (Int) -> Unit, headerChip: String, scroll: ScrollState = rememberScrollState()) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val dial = minOf(320.dp, maxWidth - 32.dp, maxHeight * .46f).coerceAtLeast(160.dp)
        // the hero has the first screen to itself; presets and tiles start below it
        val first = maxHeight - 40.dp
        val clearance = navClearance()
        // where things sit in the page at rest, in pixels from the top of this box
        val marks = remember { PageMarks() }
        var heroBottom by remember { mutableIntStateOf(0) }
        val extras = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().onGloballyPositioned { marks.top = it.positionInRoot().y }.verticalScroll(scroll).padding(bottom = clearance)) {
            HomeHeader(headerChip)
            Column(Modifier.fillMaxWidth().heightIn(min = first.coerceAtLeast(0.dp)).padding(bottom = 80.dp), verticalArrangement = Arrangement.Center) {
                Hero(dial, Modifier.onGloballyPositioned { heroBottom = (it.positionInRoot().y - marks.top).roundToInt() + it.size.height + scroll.value })
            }
            HomeExtras(onOpen, Modifier.onGloballyPositioned { marks.extras = (it.positionInRoot().y - marks.top).roundToInt() + scroll.value }.focusRequester(extras).focusGroup())
        }
        // room between the On button and the floating nav; without it only a chevron stays, off to the side of the button
        val roomy = with(LocalDensity.current) { (maxHeight - clearance).toPx() - heroBottom >= cueHeight().toPx() }
        ScrollCue(scroll, roomy, marks, extras, scope, Modifier.align(if (roomy) Alignment.BottomCenter else Alignment.BottomEnd).padding(bottom = clearance, start = 16.dp, end = 16.dp))
    }
}

private class PageMarks { var top = 0f; var extras = 0 }

/** Chevron and label together, never less than a comfortable touch target. */
@Composable
private fun cueHeight(): Dp = with(LocalDensity.current) { maxOf(48.dp, CHEVRON + CUE_LINE.toDp()) }

private val CHEVRON = 18.dp
private val CUE_LINE = 18.sp

/** Says that there is more below. Fades as the page leaves the top; a tap goes there. */
@Composable
private fun ScrollCue(scroll: ScrollState, label: Boolean, marks: PageMarks, extras: FocusRequester, scope: CoroutineScope, modifier: Modifier) {
    val a = LocalAccent.current
    val ui by Engine.ui.collectAsState()
    val still = ui.reduceMotion || LocalStillFrame.current != null
    val density = LocalDensity.current
    val fade = with(density) { 60.dp.toPx() }
    val gap = with(density) { 12.dp.roundToPx() }
    val dip = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (still || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        delay(600)
        repeat(2) { dip.animateTo(4f, tween(220)); dip.animateTo(0f, tween(260)) }
    }
    // a drag that began on the cue keeps it in place (faded out) until the finger lifts
    val drags = remember { MutableInteractionSource() }
    val dragged by drags.collectIsDraggedAsState()
    val shown by remember(scroll, fade) { derivedStateOf { scroll.maxValue > 0 && scroll.value < fade } }
    if (!shown && !dragged) return
    Column(
        modifier.heightIn(min = cueHeight()).widthIn(min = 48.dp)
            .graphicsLayer { alpha = (1f - scroll.value / fade).coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(24.dp))
            // the cue lies over the page, so it passes vertical drags on to it
            .scrollable(scroll, Orientation.Vertical, reverseDirection = true, interactionSource = drags)
            .clickable(role = Role.Button) {
                // the cue leaves during the scroll, so the pad's focus is handed to what it showed
                scope.launch {
                    val to = marks.extras - gap
                    if (still) scroll.scrollTo(to) else scroll.animateScrollTo(to)
                    runCatching { extras.requestFocus() }
                }
            }
            .semantics { contentDescription = "Show rooms and effects" }
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
    ) {
        if (label) Text("Rooms and effects", color = a.muted, fontSize = 13.sp, lineHeight = CUE_LINE, maxLines = 1)
        Canvas(Modifier.size(CHEVRON).graphicsLayer { translationY = dip.value.dp.toPx() }) {
            val w = size.width
            val stroke = 2.dp.toPx()
            drawLine(a.muted, Offset(w * .2f, w * .38f), Offset(w * .5f, w * .66f), stroke, StrokeCap.Round)
            drawLine(a.muted, Offset(w * .5f, w * .66f), Offset(w * .8f, w * .38f), stroke, StrokeCap.Round)
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun HomeHeader(chip: String, slim: Boolean = false) {
    val a = LocalAccent.current
    val st = rememberDebugState()
    Column {
    Row(Modifier.fillMaxWidth().padding(start = if (slim) 8.dp else 20.dp, end = if (slim) 0.dp else 8.dp, top = if (slim) 0.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Tone", color = a.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            modifier = Modifier.combinedClickable(onLongClick = { st.menu = true }, onClick = {}))
        Box(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp), contentAlignment = Alignment.CenterEnd) { AppChip(chip) }
        val open = LocalOpenSettings.current
        Box(Modifier.size(if (slim) 48.dp else 40.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(role = Role.Button, onClick = open).semantics { contentDescription = "Settings" }, contentAlignment = Alignment.Center) {
            SvgIcon(Icons24.SETTINGS, a.text, size = 22.dp)
        }
        Box { OverflowButton(st); DebugMenu(st) }
    }
    FailureLine(Modifier.padding(start = if (slim) 0.dp else 16.dp, end = if (slim) 0.dp else 16.dp, top = 4.dp))
    }
}

@Composable
private fun Tiles(p: Profile, modifier: Modifier, onOpen: (Int) -> Unit) {
    val s = p.space
    val rp = ReverbMath.toParams(s.controls, s.amount / 100f)
    val route by Engine.route.collectAsState()
    val virtName = when (s.virtMode) { VirtMode.AUTO -> if (route.cls == DeviceClass.HEADPHONES) "Binaural" else "Transaural"; VirtMode.HEADPHONES -> "Binaural"; VirtMode.SPEAKER -> "Transaural"; VirtMode.OFF -> "Off" }
    val maxG = p.tone.gains.max()
    val rOn = p.isEffective(Toggle.REVERB); val vOn = p.isEffective(Toggle.VIRTUALIZER); val eOn = p.isEffective(Toggle.EQ)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("Reverb", s.room.label, if (rOn) "${Fmt.sec(rp.decayMs)} · wet ${Fmt.db(rp.reverbMb / 100f)}" else "Off", rOn, Modifier.fillMaxWidth(), { onOpen(1) }) { Engine.setToggle(Toggle.REVERB, !p.switches.reverb) }
        Tile("Virtualizer", virtName, if (!vOn || s.virtMode == VirtMode.OFF) "Off" else "Strength ${Fmt.pct(s.virtStrength)}", vOn, Modifier.fillMaxWidth(), { onOpen(1) }) { Engine.setToggle(Toggle.VIRTUALIZER, !p.switches.virtualizer) }
        Tile("EQ", EqMath.shapeName(p.tone), if (eOn) "${Fmt.db(maxG)} · bass ${Fmt.db(EqMath.bassDb(p.tone.bass))}" else "Off", eOn, Modifier.fillMaxWidth(), { onOpen(2) }) { Engine.setToggle(Toggle.EQ, !p.switches.eq) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Tile(label: String, name: String, detail: String, on: Boolean, modifier: Modifier, onClick: () -> Unit, onLong: () -> Unit) {
    val a = LocalAccent.current
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).background(a.surface)
            .combinedClickable(role = Role.Button, onLongClickLabel = if (on) "Turn $label off" else "Turn $label on", onLongClick = onLong, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 16.dp).alpha(if (on) 1f else .42f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = a.muted, fontSize = 13.sp)
        Text(name, color = a.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
        Text(detail, color = a.muted, fontSize = 12.sp)
    }
}
