package app.spaceeq

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.geometry.Offset
import android.view.ViewTreeObserver
import android.view.KeyEvent
import app.spaceeq.capture.CaptureController
import app.spaceeq.capture.CaptureState
import app.spaceeq.capture.MeterSnapshot
import app.spaceeq.core.Engine
import app.spaceeq.core.EngineKind
import app.spaceeq.core.OutputInfo
import app.spaceeq.core.PlayerRow
import app.spaceeq.core.PlayerState
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.RouteInfo
import app.spaceeq.core.UiSettings
import app.spaceeq.ui.LocalStillFrame
import app.spaceeq.ui.PadTabs
import app.spaceeq.ui.SpaceEqRoot
import app.spaceeq.ui.StillFrame
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import org.robolectric.annotation.Config
import kotlin.math.exp
import kotlin.math.sin

private const val FOLDED = "w390dp-h844dp-xhdpi"
private const val UNFOLDED = "w900dp-h800dp-xhdpi"
private const val HANDHELD = "w760dp-h427dp-land-xhdpi"
private const val HANDHELD_LARGE = "w960dp-h540dp-land-xhdpi"
/** The smallest window supported, as if system bars and a cutout had taken their share. */
private const val HANDHELD_TIGHT = "w700dp-h400dp-land-xhdpi"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ScreenShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun fake(youtube: Boolean, ui: UiSettings) {
        Engine.prefs.setupDone = true
        val pkg = if (youtube) "com.google.android.youtube" else "com.spotify.music"
        val label = if (youtube) "YouTube" else "Spotify"
        val route = RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", "WH-1000XM6")
        Engine.route.value = route
        Engine.output.value = OutputInfo(route, 48000, "LDAC")
        Engine.currentApp.value = pkg
        Engine.playing.value = true
        Engine.players.value = listOf(PlayerRow(pkg, label, 41, 48000, PlayerState.PROCESSED, engine = if (youtube) EngineKind.SYSTEM else EngineKind.CAPTURE))
        Engine.ui.value = ui
        CaptureController.state.value = CaptureState(running = !youtube)
        CaptureController.meters.value = if (youtube) null else MeterSnapshot(
            listOf(-9f, -12f), listOf(1.8f, -4f), listOf(-.3f, -4f), listOf(2.4f, -2f), listOf(true, false), -2.1f, 0, 2.4f,
        )
    }

    private fun shot(name: String, tab: Int, youtube: Boolean = false, ui: UiSettings = UiSettings(), then: () -> Unit = {}, check: () -> Unit = {}) {
        fake(youtube, ui)
        val bands = FloatArray(56) { val x = it / 56f; (.66f - .34f * x + .09f * sin(it * 1.7f) + .2f * exp(-x * 9f)).coerceIn(.04f, 1f) }
        rule.mainClock.autoAdvance = false
        rule.setContent { CompositionLocalProvider(LocalStillFrame provides StillFrame(bands)) { SpaceEqRoot({}, tab, 0) } }
        rule.mainClock.advanceTimeBy(2000)
        then()
        // state written by a gesture is applied from the main looper, which the test clock does not drive
        repeat(3) { shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(1000) }
        check()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedHome() = shot("folded-home", 0)
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedTone() = shot("folded-tone", 2)
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedSpace() = shot("folded-space", 1)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun unfoldedTone() = shot("unfolded-tone", 2)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun unfoldedSpace() = shot("unfolded-space", 1, ui = UiSettings(hero = 2, spectrumStyle = 1))
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun unfoldedHome() = shot("unfolded-home", 0, ui = UiSettings(hero = 4, spectrumStyle = 2, spectrumOver = true))
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun youtubeFolded() = shot("youtube-folded-tone", 2, youtube = true)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun youtubeUnfolded() = shot("youtube-unfolded-tone", 2, youtube = true, ui = UiSettings(hero = 3))
    @Test @Config(sdk = [37], qualifiers = FOLDED, fontScale = 1.3f) fun largeFontFolded() = shot("font13-folded-tone", 2)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED, fontScale = 1.3f) fun largeFontUnfolded() = shot("font13-unfolded-tone", 2)
    /** Scrolled to the end: the last card has to clear the docked graph; a tapped point fills the readout. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedToneEnd() = shot("folded-tone-end", 2, then = {
        repeat(12) {
            rule.onRoot().performTouchInput { swipeUp(startY = height * .42f, endY = height * .1f, durationMillis = 200) }
            rule.mainClock.advanceTimeBy(1500)
        }
        rule.onNodeWithContentDescription("250 hertz band").performTouchInput { click() }
    })
    /** Dragging a point in the dock changes that band only and leaves the page where it was; a double tap zeroes it. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun dockDragAndReset() {
        var headerTop = 0f
        var before = emptyList<Float>()
        fun settle() = repeat(3) { shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(500) }
        shot("folded-tone-dragged", 2, then = {
            headerTop = rule.onNodeWithText("Tone effects").fetchSemanticsNode().positionInRoot.y
            before = Engine.profile.value.tone.gains
            rule.onNodeWithContentDescription("250 hertz band").performTouchInput { swipeUp(startY = centerY, endY = centerY - 60f, durationMillis = 300) }
        }, check = {
            val after = Engine.profile.value.tone.gains
            assertTrue("$before -> $after", after[3] > before[3])
            assertEquals(before.filterIndexed { i, _ -> i != 3 }, after.filterIndexed { i, _ -> i != 3 })
            assertEquals(headerTop, rule.onNodeWithText("Tone effects").fetchSemanticsNode().positionInRoot.y, .5f)
            settle()
            rule.onNodeWithContentDescription("250 hertz band").performTouchInput { click() }
            rule.mainClock.advanceTimeBy(80)
            rule.onNodeWithContentDescription("250 hertz band").performTouchInput { click() }
            settle()
            assertEquals(0f, Engine.profile.value.tone.gains[3], 0f)
        })
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedSettings() = shot("folded-settings", 0, then = { rule.onNodeWithContentDescription("Settings").performClick() }, check = { rule.onNodeWithText("Theme").assertExists() })
    @Test @Config(sdk = [37], qualifiers = "w844dp-h390dp-land-xhdpi") fun landscape() = shot("landscape-tone", 2)

    /** Nothing on the left pane is cut off, and the graph keeps its height. */
    private fun checkCompact() {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val density = rule.activity.resources.displayMetrics.density
        val graph = rule.onNode(hasContentDescription("Frequency graph", substring = true)).fetchSemanticsNode().boundsInRoot
        assertTrue("graph ${graph.height / density} dp", graph.height >= 120 * density - 1)
        for (d in listOf("Tone", "Space amount", "Settings")) {
            val n = rule.onNodeWithContentDescription(d).fetchSemanticsNode()
            assertEquals(d, n.size.height.toFloat(), n.boundsInRoot.height, 1f)
            assertTrue(d, n.boundsInRoot.bottom <= root.bottom)
        }
        rule.onNodeWithText("Original", substring = true, ignoreCase = true).assertExists()
    }

    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldTone() = shot("760x427-tone", 2, check = ::checkCompact)
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldSpace() = shot("760x427-space", 1)
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldHome() = shot("760x427-home", 0, ui = UiSettings(spectrumStyle = 2))
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldPipeline() = shot("760x427-pipeline", 3)
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldSettings() = shot("760x427-settings", 0, then = { rule.onNodeWithContentDescription("Settings").performClick() }, check = { rule.onNodeWithText("Theme").assertExists() })
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldYoutube() = shot("760x427-youtube-tone", 2, youtube = true, check = ::checkCompact)
    @Test @Config(sdk = [37], qualifiers = HANDHELD, fontScale = 1.3f) fun handheldLargeFont() = shot("760x427-font13-tone", 2)
    @Test @Config(sdk = [37], qualifiers = HANDHELD_TIGHT, fontScale = 1.3f) fun handheldTightLargeFont() = shot("700x400-font13-tone", 2)
    @Test @Config(sdk = [37], qualifiers = HANDHELD_TIGHT) fun handheldTight() = shot("700x400-tone", 2, check = ::checkCompact)
    @Test @Config(sdk = [37], qualifiers = HANDHELD_LARGE) fun largeHandheldTone() = shot("960x540-tone", 2, check = ::checkCompact)
    @Test @Config(sdk = [37], qualifiers = HANDHELD_LARGE) fun largeHandheldSpace() = shot("960x540-space", 1)
    @Test @Config(sdk = [37], qualifiers = HANDHELD_LARGE) fun largeHandheldHome() = shot("960x540-home", 0)

    private fun settle() = repeat(3) { shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(600) }

    /** A key as a controller would send it, through the window. */
    private fun press(code: Int, times: Int = 1) = repeat(times) {
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        settle()
    }

    /** What leaving touch mode does on a device; a key sent through the window alone does not. */
    private fun padMode() {
        rule.runOnUiThread {
            val observer = rule.activity.window.decorView.viewTreeObserver
            ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnTouchModeChanged", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(observer, false)
        }
        settle()
    }

    private fun focused(): String {
        val nodes = rule.onAllNodes(isFocused()).fetchSemanticsNodes()
        return nodes.joinToString { n -> (n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "node") }
    }

    /** D-pad: starts on the selected tab, reaches the graph, edits a point, and leaves again. */
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun padOnGraphAndVisualizer() {
        shot("760x427-focus-graph", 2, then = {
            padMode()
            assertEquals("Tone", focused())
            // right and up until the graph has the focus
            var tries = 0
            while (!focused().startsWith("Frequency graph") && tries++ < 8) press(if (tries == 1) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_UP)
            assertTrue(focused(), focused().startsWith("Frequency graph"))
            val before = Engine.profile.value.tone.gains
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
            press(KeyEvent.KEYCODE_DPAD_UP, 2)
            assertEquals(before[3] + 1f, Engine.profile.value.tone.gains[3], 1e-3f)
            press(KeyEvent.KEYCODE_BACK)
            assertTrue(focused(), focused().startsWith("Frequency graph"))
            press(KeyEvent.KEYCODE_DPAD_DOWN, 1)
            assertTrue("left the graph: " + focused(), !focused().startsWith("Frequency graph"))
        }, check = {})
    }

    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun padOnVisualizer() {
        shot("760x427-focus-visualizer", 2, then = {
            padMode()
            var tries = 0
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            while (focused() != "Space amount" && tries++ < 8) press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertEquals("Space amount", focused())
            val before = Engine.profile.value.space.amount
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
            assertEquals(before + 6, Engine.profile.value.space.amount)
            assertEquals("Space amount", focused())
        }, check = {
            press(KeyEvent.KEYCODE_DPAD_UP)
            assertTrue(focused(), focused() != "Space amount")
            press(KeyEvent.KEYCODE_DPAD_DOWN)
        })
    }

    /** Up and down move off a slider without changing it. */
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun padLeavesSliders() {
        shot("760x427-focus-slider", 1, then = {
            padMode()
            val slider = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and hasContentDescription("Space amount").not() and hasContentDescription("hertz band", substring = true).not())[0]
            slider.performSemanticsAction(SemanticsActions.RequestFocus)
            settle()
            slider.assertIsFocused()
            val before = Engine.profile.value.space.amount
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
            val moved = Engine.profile.value.space.amount
            assertTrue("$before $moved", moved > before)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            slider.assertIsNotFocused()
            assertEquals(moved, Engine.profile.value.space.amount)
        })
    }

    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun dragVisualizer() = shot("unfolded-visualizer-drag", 2, then = {
        rule.onNodeWithContentDescription("Space amount").performTouchInput { swipe(Offset(width * .1f, centerY), Offset(width * .75f, centerY), 300) }
    }, check = { assertEquals(75.0, Engine.profile.value.space.amount.toDouble(), 1.0) })

    /** L1 and R1 step through the tabs in the order shown, and the focus follows to the new one. */
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun padShoulderTabs() = shot("760x427-focus-tab", 2, then = {
        padMode()
        rule.runOnUiThread { PadTabs.step!!.invoke(1) }
        settle()
        assertEquals("Space", focused())
    })
}
