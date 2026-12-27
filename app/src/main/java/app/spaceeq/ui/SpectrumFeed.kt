package app.spaceeq.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.spaceeq.capture.CaptureController
import app.spaceeq.capture.CaptureUserService
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.SpectrumBands
import app.spaceeq.core.SpectrumFft
import app.spaceeq.core.SpectrumSmoother
import app.spaceeq.core.SpectrumTap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Band levels for the graph and the visualizer: one analysis for both, running only while one of them is on
 * screen. [tick] is read by the draws so that only the canvases are redrawn.
 */
class SpectrumFeed {
    val smoother = SpectrumSmoother()
    var tick by mutableIntStateOf(0)
    var consumers by mutableIntStateOf(0)
}

val LocalSpectrumFeed = compositionLocalOf { SpectrumFeed() }

/** The shared feed, counted as in use while the caller is composed and [active]. */
@Composable
fun spectrumConsumer(active: Boolean): SpectrumFeed {
    val feed = LocalSpectrumFeed.current
    DisposableEffect(feed, active) {
        if (active) feed.consumers++
        onDispose { if (active) feed.consumers-- }
    }
    return feed
}

@Composable
fun rememberSpectrumFeed(covered: Boolean): SpectrumFeed {
    val still = LocalStillFrame.current
    val feed = remember { SpectrumFeed().also { f -> still?.let { f.smoother.snap(it.spectrum) } } }
    val on = feed.consumers > 0 && still == null && !covered
    val owner = LocalLifecycleOwner.current
    val ui by Engine.ui.collectAsState()
    val speed by rememberUpdatedState(ui.spectrumSpeed)
    LaunchedEffect(on, owner) {
        if (!on) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            SpectrumTap.acquire()
            try {
                coroutineScope {
                    val target = FloatArray(SpectrumBands.COUNT)
                    launch(Dispatchers.Default) { analyse(target) }
                    var last = withFrameNanos { it }
                    while (isActive) {
                        val t = withFrameNanos { it }
                        val moving = feed.smoother.step(target, ((t - last) / 1e9f).coerceIn(0f, .05f), speed)
                        last = t
                        if (moving) feed.tick++ else delay(60)
                    }
                }
            } finally { SpectrumTap.release() }
        }
    }
    return feed
}

/** True while the current app is on the capture engine; read directly, so meter updates do not recompose anything. */
private fun fromCapture(): Boolean =
    CaptureController.meters.value != null && Engine.players.value.firstOrNull { it.pkg == Engine.currentApp.value }?.engine != EngineKind.SYSTEM

/** About thirty times a second: the newest audio of whichever engine is playing, as band levels in [target]. */
private suspend fun analyse(target: FloatArray) {
    val fft = SpectrumFft()
    val samples = FloatArray(fft.size)
    val visualizer = FloatArray(SpectrumTap.visualizer.size / 2 + 1)
    var seen = SpectrumTap.ring.written
    var quiet = 0
    while (true) {
        if (fromCapture()) {
            val written = SpectrumTap.ring.written
            if (written != seen) {
                seen = written; quiet = 0
                SpectrumTap.ring.latest(samples)
                SpectrumBands.map(fft.analyze(samples), CaptureUserService.RATE / fft.size.toFloat(), target)
            } else if (++quiet > 3) target.fill(0f)
        } else {
            if (System.currentTimeMillis() - SpectrumTap.visualizerAt < 250) {
                SpectrumBands.visualizerMagnitudes(SpectrumTap.visualizer, visualizer)
                SpectrumBands.map(visualizer, SpectrumTap.visualizerRate / SpectrumTap.visualizer.size.toFloat(), target)
            } else target.fill(0f)
        }
        delay(33)
    }
}
