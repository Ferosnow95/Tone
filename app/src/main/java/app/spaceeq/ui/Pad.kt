package app.spaceeq.ui

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.unit.dp
import app.spaceeq.core.Engine

/** Hold: original, shared by the pill on screen and the X button. */
object CompareHold {
    var held by mutableStateOf(false)
        private set

    fun set(on: Boolean) {
        if (on == held) return
        held = on
        Engine.setCompare(on)
    }
}

/** Shoulder buttons reach the tab state through here. */
object PadTabs {
    var step: ((Int) -> Unit)? = null
}

/** True while a D-pad, stick or keyboard is in use; touching the screen turns it off again. */
@Composable
fun padInUse(): Boolean = LocalInputModeManager.current.inputMode == InputMode.Keyboard

/** Left and right adjust a focused control; up and down are left alone, so focus can move on. */
fun Modifier.padAdjust(onStep: (Int) -> Unit, onDone: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    val dir = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
    if (dir == 0) false else {
        if (e.type == KeyEventType.KeyDown) onStep(dir) else onDone()
        true
    }
}

/** A Material slider also takes up and down for itself, which would trap focus on it. */
fun Modifier.sliderPad(): Modifier = composed {
    val focus = LocalFocusManager.current
    onPreviewKeyEvent { e ->
        val dir = when (e.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; else -> null }
        if (dir == null) false else { if (e.type == KeyEventType.KeyDown) focus.moveFocus(dir); true }
    }
}

/** For controls in menus and Material dialogs, which live in windows of their own. */
fun Modifier.focusBorder(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val show = focused && padInUse()
    onFocusChanged { focused = it.hasFocus }.border(2.dp, if (show) LocalAccent.current.primary else Color.Transparent, RoundedCornerShape(16.dp))
}

/** The accent ring round whatever has focus in this window. Place it last, over the content. */
@Composable
fun FocusRing() {
    if (!padInUse()) return
    val a = LocalAccent.current
    val view = LocalView.current
    var target by remember { mutableStateOf<Rect?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnPreDrawListener {
            val r = Rect()
            if (view.hasFocus()) view.getFocusedRect(r)
            // with nothing focused the view reports its own bounds
            val next = r.takeUnless { it.isEmpty || it.width() >= view.width && it.height() >= view.height }
            if (next != target) target = next
            true
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        view.invalidate()
        onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
    }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val r = target ?: return@Canvas
        val out = 3.dp.toPx()
        val at = Offset(r.left - origin.x - out, r.top - origin.y - out)
        // kept inside the window, so a control at an edge still shows a whole ring
        val half = 1.5.dp.toPx()
        val x0 = at.x.coerceAtLeast(half); val y0 = at.y.coerceAtLeast(half)
        val x1 = (at.x + r.width() + 2 * out).coerceAtMost(size.width - half); val y1 = (at.y + r.height() + 2 * out).coerceAtMost(size.height - half)
        if (x1 <= x0 || y1 <= y0) return@Canvas
        val s = Size(x1 - x0, y1 - y0)
        val radius = CornerRadius(minOf(18.dp.toPx(), s.minDimension / 2))
        drawRoundRect(a.bg, Offset(x0, y0), s, radius, style = Stroke(6.dp.toPx()))
        drawRoundRect(a.primary, Offset(x0, y0), s, radius, style = Stroke(3.dp.toPx()))
    }
}
