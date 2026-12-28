package app.spaceeq.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import app.spaceeq.core.Swipe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val EASE = CubicBezierEasing(.2f, .8f, .2f, 1f)

/**
 * The tabs side by side: a sideways swipe drags the page and its neighbour, a tap on the navigation slides to the
 * chosen one. Sliders and other controls that move sideways see the touch first and keep it.
 * Not a HorizontalPager: that one also turns the page when a D-pad runs out of things to focus in a direction.
 */
@Composable
fun SwipePages(tab: Int, order: List<Int>, onTab: (Int) -> Unit, enabled: Boolean, reduceMotion: Boolean, page: @Composable (Int) -> Unit) {
    var current by remember { mutableIntStateOf(tab) }
    // the page beside the current one while either moves; side is +1 when it is on the right
    var other by remember { mutableStateOf<Int?>(null) }
    var side by remember { mutableIntStateOf(1) }
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val job = remember { arrayOfNulls<Job>(1) }
    val row by rememberUpdatedState(order)
    val still by rememberUpdatedState(reduceMotion)

    fun settle() {
        job[0]?.cancel()
        if (still) { offset = 0f; other = null; return }
        job[0] = scope.launch {
            animate(offset, 0f, animationSpec = tween(280, easing = EASE)) { v, _ -> offset = v }
            other = null
        }
    }

    /** Makes [next] the current page where it stands on screen; the old one becomes its neighbour. */
    fun turn(next: Int, at: Int) {
        val old = current
        current = next; other = old; side = -at
        offset = (offset + at).coerceIn(-1f, 1f)
        settle()
    }

    LaunchedEffect(tab) {
        if (tab != current) {
            offset = 0f
            turn(tab, if (row.indexOf(tab) >= row.indexOf(current)) 1 else -1)
        }
    }

    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { width = it.width.coerceAtLeast(1) }.draggable(
            rememberDraggableState { px ->
                val next = offset + px / width
                val s = Swipe.side(next)
                if (other == null || s != side) { side = s; other = Swipe.neighbour(row, current, s) }
                offset = Swipe.drag(offset, px / width, other != null)
            },
            Orientation.Horizontal, enabled = enabled,
            onDragStarted = { job[0]?.cancel() },
            onDragStopped = { v ->
                val next = other
                if (next != null && Swipe.side(offset) == side && Swipe.commits(offset, v / density)) {
                    turn(next, side)
                    onTab(next)
                } else settle()
            },
        ),
    ) {
        listOfNotNull(current, other).distinct().sorted().forEach { t ->
            key(t) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = (if (t == current) offset else offset + side) * width }) { page(t) }
            }
        }
    }
}
