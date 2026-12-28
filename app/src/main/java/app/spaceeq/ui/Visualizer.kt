package app.spaceeq.ui

import android.animation.ValueAnimator
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.spaceeq.core.Engine
import app.spaceeq.core.VizMath
import kotlin.math.roundToInt

private fun setAmount(v: Int) = Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = v)) }

private fun tick(view: View, amount: Int) =
    view.performHapticFeedback(if (amount % 5 == 0) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.TEXT_HANDLE_MOVE)

/** The unfolded card: room, output and on/off above the bars. */
@Composable
fun VisualizerCard(modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val s = spaceSummary()
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(a.surface).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(s.title, color = a.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(s.output, s.status).joinToString(" · "), color = if (s.conflict) Accents.WARNING.primary else a.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            PowerPill()
        }
        VizBars(Modifier.fillMaxWidth().weight(1f))
    }
}

/** The compact strip: the same in one slim row. */
@Composable
fun VisualizerStrip(modifier: Modifier = Modifier) {
    val a = LocalAccent.current
    val s = spaceSummary()
    Row(
        modifier.clip(RoundedCornerShape(20.dp)).background(a.surface).padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.title, color = a.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(s.status ?: s.output, color = if (s.conflict) Accents.WARNING.primary else a.muted, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            VizBars(Modifier.fillMaxWidth().weight(1f))
        }
        PowerPill()
    }
}

/** Mirrored bars from the shared band data; dragging across them, or left and right on a D-pad, sets the Space amount. */
@Composable
private fun VizBars(modifier: Modifier) {
    val a = LocalAccent.current
    val view = LocalView.current
    val profile by Engine.profile.collectAsState()
    val enabled by Engine.enabled.collectAsState()
    val ui by Engine.ui.collectAsState()
    val amount = profile.space.amount
    val current by rememberUpdatedState(amount)
    var animators by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    // the system setting may have changed while the app was away
    LifecycleResumeEffect(Unit) { animators = ValueAnimator.areAnimatorsEnabled(); onPauseOrDispose {} }
    val moving = enabled && animators && !ui.reduceMotion
    val feed = spectrumConsumer(moving)

    Canvas(
        modifier
            .semantics {
                contentDescription = "Space amount"
                stateDescription = "$amount percent"
                progressBarRangeInfo = ProgressBarRangeInfo(amount.toFloat(), 0f..100f)
                setProgress { v -> setAmount(v.roundToInt().coerceIn(0, 100)); Engine.endGesture(); true }
            }
            .padAdjust({ d ->
                val next = VizMath.step(Engine.profile.value.space.amount, d)
                if (next != current) { setAmount(next); tick(view, next) }
            }, Engine::endGesture)
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                    var last = current
                    fun move(x: Float) {
                        val next = VizMath.amountAt(x, size.width.toFloat())
                        if (next != last) { last = next; setAmount(next); tick(view, next) }
                    }
                    move(down.position.x)
                    try {
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            move(ch.position.x)
                            ch.consume()
                        }
                    } finally {
                        Engine.endGesture()
                        view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    }
                }
            },
    ) {
        feed.tick
        val level = feed.smoother.level
        val w = size.width; val h = size.height
        // fewer bars where the strip is narrow, so that each stays visible
        val bars = minOf(VizMath.BARS, (w / 6.dp.toPx()).toInt()).coerceAtLeast(1)
        val bw = w / bars
        val thick = bw * .62f
        for (i in 0 until bars) {
            val v = if (moving) level[VizMath.band(i, bars, level.size)] else 0f
            val bh = VizMath.barHeight(v, enabled, h, minOf(thick, 5.dp.toPx()))
            drawRoundRect(a.primary, Offset(i * bw + (bw - thick) / 2, (h - bh) / 2), Size(thick, bh), CornerRadius(thick / 2), alpha = VizMath.barAlpha(i, bars, amount))
        }
        val line = 3.dp.toPx()
        val x = (amount / 100f * w).coerceIn(line / 2, w - line / 2)
        drawRoundRect(a.text, Offset(x - line / 2, 0f), Size(line, h), CornerRadius(line / 2))
    }
}
