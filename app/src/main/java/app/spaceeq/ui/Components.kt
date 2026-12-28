package app.spaceeq.ui

import app.spaceeq.core.LayoutKind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val LocalAccent = compositionLocalOf { Accents.NEUTRAL }
val LocalOpenSettings = compositionLocalOf<() -> Unit> { {} }
val LocalOpenPipeline = compositionLocalOf<() -> Unit> { {} }
/** Goes to the Preamp card in Dynamics. */
val LocalOpenPreamp = compositionLocalOf<() -> Unit> { {} }

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val a = LocalAccent.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(a.surface).padding(if (LocalLayout.current == LayoutKind.COMPACT) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
fun H2(text: String) = Text(text, color = LocalAccent.current.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun ScreenHeader(title: String, subtitle: String, chip: String?, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(title, color = a.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = a.muted, fontSize = 14.sp)
        }
        if (chip != null) AppChip(chip)
    }
}

/** The current app and engine; opens the Pipeline screen. */
@Composable
fun AppChip(text: String, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val open = LocalOpenPipeline.current
    val failed = captureFailure() != null
    Row(
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(14.dp)).background(a.surfaceHigh).clickable(role = Role.Button, onClickLabel = "Open Pipeline", onClick = open)
            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (failed) SvgIcon(Icons24.WARNING, Accents.WARNING.primary, size = 14.dp) else Box(Modifier.size(10.dp).clip(CircleShape).background(a.primary))
        Text(text, color = a.text, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun LabeledSlider(
    label: String, value: Float, valueText: String, onChange: (Float) -> Unit, modifier: Modifier = Modifier, steps: Int = 0,
    range: ClosedFloatingPointRange<Float> = 0f..1f, switch: Boolean? = null, onSwitch: (Boolean) -> Unit = {},
) {
    val a = LocalAccent.current
    val dim = if (switch == false) .45f else 1f
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = a.text.copy(alpha = dim), fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(valueText, color = a.muted.copy(alpha = dim), fontSize = 14.sp)
                if (switch != null) FxSwitch(switch, onSwitch, label)
            }
        }
        Slider(
            modifier = Modifier.sliderPad(),
            value = value, onValueChange = onChange, valueRange = range, steps = steps,
            onValueChangeFinished = { app.spaceeq.core.Engine.endGesture() },
            colors = SliderDefaults.colors(thumbColor = a.primary, activeTrackColor = a.primary, inactiveTrackColor = a.surfaceHigh, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
        )
    }
}

/** Single-choice segmented row in the style of the mocks. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(1.dp, a.muted.copy(alpha = .55f), RoundedCornerShape(20.dp))) {
        options.forEachIndexed { i, o ->
            BoxWithConstraints(
                Modifier.weight(1f).height(40.dp).background(if (i == selected) a.container else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onSelect(i) }.semantics { this.selected = i == selected },
                contentAlignment = Alignment.Center,
            ) {
                // large text in a narrow pane shrinks to its segment instead of being cut off
                val fit = with(LocalDensity.current) { minOf(14.sp.toDp(), maxWidth / maxOf(5f, o.length * .64f)).toSp() }
                Text(o, color = a.text, fontSize = fit, maxLines = 1, softWrap = false, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun PresetChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val a = LocalAccent.current
    val r by animateDpAsState(if (selected) 20.dp else 12.dp, label = "chipRadius")
    Box(
        Modifier.height(40.dp).clip(RoundedCornerShape(r)).border(BorderStroke(1.dp, if (selected) a.primary else a.outline), RoundedCornerShape(r))
            .background(if (selected) a.container else Color.Transparent).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = a.text, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/** Draws an SVG path (24 unit box, stroke only) in the given colour. */
@Composable
fun SvgIcon(d: String, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    val path = remember(d) { PathParser().parsePathString(d).toPath() }
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

object Icons24 {
    const val HOME = "M4 11l8-7 8 7v9h-5v-6H9v6H4z"
    const val SPACE = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zm0 4a5 5 0 1 1 0 10 5 5 0 0 1 0-10z"
    const val TONE = "M4 18V6M9 18v-8M14 18V9M19 18v-5"
    const val DYNAMICS = "M3 12h3l3-7 4 14 3-9 2 2h3"
    const val SETTINGS = "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4"
    const val REFRESH = "M20 12a8 8 0 1 1-2.3-5.6M20 4v4h-4"
    const val WARNING = "M12 4L2.5 20h19zM12 10v4.5M12 17.2v.1"
}

fun Modifier.a11y(desc: String) = semantics { contentDescription = desc }

/** Compact M3 switch in the accent colours. */
@Composable
fun FxSwitch(checked: Boolean, onChecked: (Boolean) -> Unit, name: String, modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    androidx.compose.material3.Switch(
        checked, onChecked, modifier.semantics { contentDescription = "$name on or off" },
        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = a.primary, checkedThumbColor = a.onPrimary, uncheckedTrackColor = a.surfaceHigh, uncheckedThumbColor = a.muted, uncheckedBorderColor = a.outline),
    )
}

@Composable
fun HeaderSwitch(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, sub: String? = null) {
    val a = LocalAccent.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            H2(title)
            if (sub != null) Text(sub, color = a.muted, fontSize = 12.sp)
        }
        FxSwitch(checked, onChecked, title)
    }
}

/** Chips that wrap onto further lines instead of running off the edge. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChipFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** Bottom padding that keeps scrolling content clear of the floating nav pill: pill 68 dp + margin 18 dp + a gap, plus the system navigation bar. */
@Composable
fun navClearance(): Dp = LocalNavClearance.current
    ?: (68.dp + 18.dp + 24.dp + LocalDockExtra.current + androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars.asPaddingValues().calculateBottomPadding())

/** Set where no pill floats over the content. */
val LocalNavClearance = androidx.compose.runtime.compositionLocalOf<Dp?> { null }

/** The layout the window size asked for. */
val LocalLayout = androidx.compose.runtime.compositionLocalOf { LayoutKind.FOLDED }

/** Space above the first card where a pane has no header of its own. */
@Composable
fun topGap(): Dp = if (LocalLayout.current == LayoutKind.COMPACT) 8.dp else 18.dp

/** Extra height the nav pill takes while it holds the graph; screens add it to their bottom padding. */
val LocalDockExtra = androidx.compose.runtime.compositionLocalOf { 0.dp }
