package app.spaceeq

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.assertIsDisplayed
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
        Engine.updateProfile { app.spaceeq.core.Profile() }
        Engine.autoEqSaved.value = emptyMap(); Engine.ddcSaved.value = emptyMap()
        app.spaceeq.core.ReverbSupport.unavailable.value = false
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

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedSettings() = shot("folded-settings", 0, then = { rule.onNodeWithContentDescription("Settings").performClick() }, check = { rule.onNodeWithText("Saved outputs").assertExists() })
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
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldSettings() = shot("760x427-settings", 0, then = { rule.onNodeWithContentDescription("Settings").performClick() }, check = { rule.onNodeWithText("Appearance").assertExists() })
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

    // ---- 0.3.2: menus

    private fun exists(text: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** Scrolls the node into view through the semantics tree, then lets the frame settle. */
    private fun reveal(text: String) {
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText(text).performScrollTo()
        rule.mainClock.autoAdvance = false
        settle()
    }

    /** A popup or a sheet is a window of its own, so the whole screen is captured. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun screen(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage("build/shots/$name.png")

    private fun save() {
        val eq = app.spaceeq.core.AutoEqProfile("Sony WH-1000XM6", "oratory1990", "x", -6.2f, emptyList())
        val hd = app.spaceeq.core.AutoEqProfile("Sennheiser HD 600", "crinacle", "y", -5.1f, emptyList())
        Engine.autoEqSaved.value = mapOf(
            Engine.route.value.key to app.spaceeq.core.AutoEqAssign(Engine.route.value.key, "WH-1000XM6", eq),
            "desk" to app.spaceeq.core.AutoEqAssign("desk", "HD 600 on the desk amp", hd),
        )
        Engine.ddcSaved.value = mapOf("iem" to app.spaceeq.core.DdcAssign("iem", "Wired IEM", app.spaceeq.core.DdcData("Moondrop Aria", 48000, 8, List(app.spaceeq.core.Grid.N) { 0f })))
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedDynamics() = shot("folded-dynamics", 4)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun unfoldedDynamics() = shot("unfolded-dynamics", 4)
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun handheldDynamics() = shot("760x427-dynamics", 4)

    /** Home is not offered when unfolded; the graph takes the left pane and the visualizer is a strip. */
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun unfoldedHasNoHome() = shot("unfolded-no-home", 0, check = {
        assertTrue(!exists("Home"))
        assertTrue(exists("Tone effects"))
        val density = rule.activity.resources.displayMetrics.density
        val graph = rule.onNode(hasContentDescription("Frequency graph", substring = true)).fetchSemanticsNode().boundsInRoot.height / density
        val bars = rule.onNodeWithContentDescription("Space amount").fetchSemanticsNode().boundsInRoot.height / density
        assertTrue("graph $graph dp", graph > 420)
        assertTrue("bars $bars dp", bars in 30f..80f)
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun dropdown() {
        fake(false, UiSettings())
        rule.setContent { CompositionLocalProvider(LocalStillFrame provides StillFrame(FloatArray(56) { .4f })) { SpaceEqRoot({}, 1, 0) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Room: Hall").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(exists("Cathedral"))
        screen("folded-dropdown")
        rule.onNodeWithText("Plate").performClick()
        rule.waitForIdle()
        assertEquals(app.spaceeq.core.RoomPreset.PLATE, Engine.profile.value.space.room)
    }

    private fun sheet(name: String) {
        fake(false, UiSettings())
        Engine.updateProfile { it.copy(switches = it.switches.copy(convolver = true), capture = it.capture.copy(convolverFile = "builtin:Church.flac")) }
        rule.setContent { CompositionLocalProvider(LocalStillFrame provides StillFrame(FloatArray(56) { .4f })) { SpaceEqRoot({}, 1, 0) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Impulse response: Church").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        for (group in listOf("Rooms", "Surround", "Import")) assertTrue(group, exists(group))
        screen(name)
        rule.onNodeWithText("Surround, medium").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("builtin:CorredHRTF_Surround1.wav", Engine.profile.value.capture.convolverFile)
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun sheetFolded() = sheet("folded-sheet")
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun sheetHandheld() = sheet("760x427-sheet")

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun appearance() = shot("folded-settings-appearance", 0, then = {
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        rule.onNodeWithText("Appearance").performClick()
    }, check = { assertTrue(exists("Theme")); assertTrue(exists("Peak hold")) })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun savedOutputs() = shot("folded-settings-saved", 0, then = {
        save()
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        rule.onNodeWithText("Saved outputs").performClick()
        settle()
        rule.mainClock.autoAdvance = true
        rule.onAllNodes(androidx.compose.ui.test.hasText("Forget"))[2].performScrollTo()
        rule.mainClock.autoAdvance = false
    }, check = { assertTrue(exists("HD 600 on the desk amp")); assertTrue(exists("Wired IEM")) })

    /** The sound screen shows the profile of this output only. */
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun autoEqShowsOneProfile() = shot("unfolded-autoeq", 2, then = {
        save()
        Engine.autoEq.value = Engine.autoEqSaved.value[Engine.route.value.key]
    }, check = {
        assertTrue(exists("Sony WH-1000XM6"))
        assertTrue(!exists("HD 600"))
    })

    private fun needsCapture(name: String) = shot(name, 1, youtube = true, then = {
        repeat(8) {
            rule.onRoot().performTouchInput { swipe(Offset(width * .75f, height * .45f), Offset(width * .75f, height * .08f), 200) }
            rule.mainClock.advanceTimeBy(1500)
        }
    }, check = {
        assertTrue(exists("Needs capture"))
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun needsCaptureFolded() = needsCapture("folded-youtube-needs-capture")
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun needsCaptureUnfolded() = needsCapture("unfolded-youtube-needs-capture")

    private fun failed() {
        CaptureController.state.value = CaptureState(fallbacks = mapOf("com.spotify.music" to "recording refused by the system"))
        Engine.players.value = Engine.players.value.map { it.copy(engine = EngineKind.SYSTEM) }
        CaptureController.meters.value = null
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun captureFailureOnTone() = shot("folded-capture-failed", 2, then = { failed() }, check = { assertTrue(exists("Retry")) })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun pipelineFromChip() = shot("folded-pipeline-failed", 2, then = {
        failed()
        settle()
        rule.onNodeWithText("Spotify · System").performClick()
    }, check = {
        assertTrue(exists("Where Tone") || exists("Tone chain"))
        rule.onNodeWithContentDescription("Back").assertExists()
    })

    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun captureFailureHandheld() = shot("760x427-capture-failed", 2, then = { failed() }, check = ::checkCompact)

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun reverbUnavailable() = shot("folded-youtube-no-reverb", 1, youtube = true, then = {
        app.spaceeq.core.ReverbSupport.unavailable.value = true
    }, check = { assertTrue(exists("Not available on this device")) })

    /** A card that is off starts closed; switching it on opens it, and closing it is remembered. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun cardsRememberTheirState() = shot("folded-cards", 4, then = {
        // an effect at zero starts closed
        assertTrue(!exists("Night mode"))
        Engine.updateProfile { it.copy(tone = it.tone.copy(dynamics = 30)) }
        settle()
        assertTrue(exists("Night mode"))
        rule.onNodeWithText("Compressor").performClick()
        settle()
        assertEquals(false, Engine.ui.value.cards["comp"])
        assertTrue(!exists("Night mode"))
        rule.onNodeWithText("Compressor").performClick()
        settle()
        assertTrue(exists("Night mode"))
        rule.onNodeWithContentDescription("Dynamics on or off").assertDoesNotExist()
        rule.onNodeWithContentDescription("Compressor on or off").performClick()
        settle()
        assertTrue(!exists("Night mode"))
    })

    // ---- 0.3.2: effects

    private fun points() = app.spaceeq.core.ParametricConfig(true, listOf(
        app.spaceeq.core.PeqBand(app.spaceeq.core.PeqType.LOW_SHELF, 90f, 5f, .7f),
        app.spaceeq.core.PeqBand(freq = 400f, gainDb = -3f, q = 1.2f),
        app.spaceeq.core.PeqBand(freq = 1800f, gainDb = 6f, q = 2f, channel = app.spaceeq.core.PeqChannel.LEFT),
        app.spaceeq.core.PeqBand(freq = 3200f, gainDb = -5f, q = 2f, channel = app.spaceeq.core.PeqChannel.RIGHT),
        app.spaceeq.core.PeqBand(app.spaceeq.core.PeqType.HIGH_SHELF, 9000f, 3f, .7f),
    ))

    private fun everything() {
        Engine.updateProfile { p ->
            p.copy(
                tone = p.tone.copy(dynamics = 40, dynBass = 30, warmth = 20),
                switches = p.switches.copy(crossfeed = true, widen = true, convolver = true),
                capture = p.capture.copy(convolverFile = "builtin:CorredHRTF_Surround2.wav", widen = 40),
                fx = app.spaceeq.core.EffectsConfig(
                    compander = app.spaceeq.core.CompanderConfig(true, gains = listOf(-.6f, -.3f, 0f, 0f, .2f, .4f, .3f)),
                    tube = app.spaceeq.core.TubeConfig(true, 3f),
                    virtualBass = app.spaceeq.core.VirtualBassConfig(true, 40, 80),
                    loudness = app.spaceeq.core.DynLoudnessConfig(true),
                    hearing = app.spaceeq.core.HearingConfig(true, 60),
                    earSafety = app.spaceeq.core.EarSafetyConfig(true, app.spaceeq.core.SafetyMode.AUTO_GUARD),
                    liveProg = app.spaceeq.core.LiveProgConfig().add("builtin:stereowide.eel").depth(true),
                    reverb = app.spaceeq.core.ReverbEngineConfig(19, true),
                ),
            )
        }
        app.spaceeq.core.FxRepo.init(rule.activity)
        app.spaceeq.core.FxRepo.saveHearing(Engine.route.value.key, app.spaceeq.core.HearingResult(listOf(1f, 0f, 2f, 5f, 6f), listOf(0f, 1f, 1f, 3f, 8f), "WH-1000XM6"))
        app.spaceeq.core.FxRepo.dose.value = app.spaceeq.core.DoseSnapshot(12f, 64f, 95, 76f, 0f)
        app.spaceeq.core.FxStatus.set(app.spaceeq.core.FxId.TUBE, app.spaceeq.core.FxState.Failed("the engine refused it"))
    }

    private fun parametric(name: String, youtube: Boolean = false) = shot(name, 2, youtube = youtube, then = {
        Engine.updateProfile { it.copy(fx = it.fx.copy(parametric = points())) }
        settle()
        rule.onNodeWithContentDescription("Point 3", substring = true).performTouchInput { click() }
    }, check = { assertTrue(exists("3/5")); app.spaceeq.core.FxStatus.clear() })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun parametricFolded() = parametric("parametric-folded")
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun parametricUnfolded() = parametric("parametric-unfolded")
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun parametricHandheld() = parametric("parametric-760x427")
    @Test @Config(sdk = [37], qualifiers = FOLDED, fontScale = 1.3f) fun parametricLargeFont() = parametric("parametric-folded-font13")
    /** A tall window shows the whole editor and every card at once. */
    @Test @Config(sdk = [37], qualifiers = "w390dp-h1900dp-xhdpi") fun parametricEditor() = parametric("parametric-editor")

    /** Long-press on empty graph adds a point; dragging it changes frequency and gain. */
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun parametricGestures() = shot("parametric-gestures", 2, then = {
        Engine.updateProfile { it.copy(fx = it.fx.copy(parametric = app.spaceeq.core.ParametricConfig(true))) }
        settle()
        val graph = rule.onNode(hasContentDescription("Frequency graph", substring = true))
        rule.mainClock.autoAdvance = true
        graph.performTouchInput { down(Offset(width * .5f, height * .3f)); advanceEventTime(1000); up() }
        rule.waitForIdle()
        val added = Engine.profile.value.fx.parametric.bands.single()
        assertTrue("$added", added.gainDb > 0f && added.freq in 400f..1000f)
        rule.onNodeWithContentDescription("Point 1", substring = true).performTouchInput { swipe(center, center + Offset(200f, 120f), 400) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val moved = Engine.profile.value.fx.parametric.bands.single()
        assertTrue("$added -> $moved", moved.freq > added.freq && moved.gainDb < added.gainDb)
    })

    private fun cards(name: String, tab: Int, youtube: Boolean = false) = shot(name, tab, youtube = youtube, then = { everything() }, check = { app.spaceeq.core.FxStatus.clear() })

    @Test @Config(sdk = [37], qualifiers = "w390dp-h2600dp-xhdpi") fun allTone() = cards("cards-tone", 2)
    @Test @Config(sdk = [37], qualifiers = "w390dp-h2600dp-xhdpi") fun allSpace() = cards("cards-space", 1)
    @Test @Config(sdk = [37], qualifiers = "w390dp-h2900dp-xhdpi") fun allDynamics() = cards("cards-dynamics", 4)
    @Test @Config(sdk = [37], qualifiers = "w390dp-h3400dp-xhdpi", fontScale = 1.3f) fun allDynamicsLargeFont() = cards("cards-dynamics-font13", 4)
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun cardsUnfolded() = cards("cards-unfolded-dynamics", 4)
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun cardsHandheld() = cards("cards-760x427-space", 1)
    @Test @Config(sdk = [37], qualifiers = "w390dp-h1900dp-xhdpi") fun youtubeTone() = cards("needs-capture-tone", 2, youtube = true)
    @Test @Config(sdk = [37], qualifiers = "w390dp-h1900dp-xhdpi") fun youtubeSpace() = cards("needs-capture-space", 1, youtube = true)
    @Test @Config(sdk = [37], qualifiers = "w900dp-h1400dp-xhdpi") fun youtubeDynamics() = cards("needs-capture-dynamics", 4, youtube = true)
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun youtubeDynamicsFolded() = cards("needs-capture-dynamics-folded", 4, youtube = true)

    private fun tap(description: String) {
        rule.onNodeWithContentDescription(description).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun scriptsCard(stack: app.spaceeq.core.LiveProgConfig = app.spaceeq.core.LiveProgConfig()) {
        fake(false, UiSettings())
        Engine.updateProfile { it.copy(fx = it.fx.copy(liveProg = stack)) }
        app.spaceeq.core.FxStatus.clear()
        rule.setContent { CompositionLocalProvider(LocalStillFrame provides StillFrame(FloatArray(56) { .4f })) { SpaceEqRoot({}, 4, 0) } }
        rule.waitForIdle()
        app.spaceeq.core.FxRepo.init(rule.activity)
        rule.onNodeWithText("Scripts").performScrollTo()
        // a card that is on is open already
        if (!exists("Add script")) rule.onNodeWithText("Scripts").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun picker(name: String) {
        scriptsCard()
        tap("Add script")
        for (t in listOf("Fix", "De-esser", "Import")) assertTrue(t, exists(t))
        screen(name)
        rule.onNodeWithText("De-esser").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf("builtin:deesser.eel"), Engine.profile.value.fx.liveProg.stack.map { it.id })
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun scriptPickerFolded() = picker("scripts-sheet-folded")
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun scriptPickerHandheld() = picker("scripts-sheet-760x427")
    /** A tall window shows every group at once. */
    @Test @Config(sdk = [37], qualifiers = "w390dp-h2200dp-xhdpi") fun scriptPickerWhole() {
        scriptsCard()
        tap("Add script")
        screen("scripts-sheet-groups")
    }

    private fun three() = app.spaceeq.core.LiveProgConfig().add("builtin:viper_dynamicbass_preset.eel").add("builtin:tremolo.eel").add("builtin:tape.eel")
        .enable("builtin:tremolo.eel", false)

    private fun stack(name: String, then: () -> Unit = {}) {
        scriptsCard(three())
        then()
        // to the end of the page, clear of the floating bar
        repeat(3) {
            rule.onRoot().performTouchInput { swipe(Offset(width * .75f, height * .5f), Offset(width * .75f, height * .2f), 300) }
            rule.waitForIdle()
        }
        screen(name)
        app.spaceeq.core.FxStatus.clear()
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun scriptStackFolded() = stack("scripts-three-folded") {
        rule.onNodeWithContentDescription("Add script").assertIsNotEnabled()
        assertTrue(exists("Three scripts is the limit"))
    }
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun scriptStackUnfolded() = stack("scripts-three-unfolded")
    @Test @Config(sdk = [37], qualifiers = HANDHELD) fun scriptStackHandheld() = stack("scripts-three-760x427")
    @Test @Config(sdk = [37], qualifiers = "w390dp-h1500dp-xhdpi") fun scriptStackExpanded() = stack("scripts-three-expanded") {
        rule.onNodeWithText("2. Tremolo and auto-pan").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(exists("Rate (Hz)"))
    }
    @Test @Config(sdk = [37], qualifiers = FOLDED, fontScale = 1.3f) fun scriptStackFailed() = stack("scripts-three-failed") {
        app.spaceeq.core.FxStatus.setScript("builtin:tape.eel", app.spaceeq.core.FxState.Failed("the script produced invalid audio and was switched off"))
        rule.waitForIdle()
        assertTrue(exists("Failed:"))
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun scriptPipeline() = shot("scripts-pipeline", 3, then = {
        Engine.updateProfile { it.copy(fx = it.fx.copy(liveProg = three().enable("builtin:tremolo.eel", true).depth(true))) }
    }, check = { assertTrue(exists("Bass presets")); assertTrue(exists("Tremolo")) })

    /** Every control of a row works from the D-pad, and an entry can be moved twice without losing the place. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun scriptRowsFromThePad() {
        scriptsCard(three())
        fun ids() = Engine.profile.value.fx.liveProg.stack.map { it.id.removePrefix("builtin:").removeSuffix(".eel") }
        padMode()
        val down = rule.onNodeWithContentDescription("Move Tape up")
        down.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        down.assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.waitForIdle()
        assertEquals(listOf("tape", "viper_dynamicbass_preset", "tremolo"), ids())
        for (d in listOf("Move Tape down", "Remove Tape", "Tape on or off")) rule.onNodeWithContentDescription(d).assertExists()
        tap("Tape on or off")
        assertEquals(false, Engine.profile.value.fx.liveProg.stack.first().on)
        tap("Remove Tape")
        assertEquals(listOf("viper_dynamicbass_preset", "tremolo"), ids())
        rule.onNodeWithContentDescription("Add script").assertIsEnabled()
    }

    private fun hearing(name: String, to: Int) = shot(name, 2, then = {
        app.spaceeq.core.FxRepo.init(rule.activity)
        app.spaceeq.core.FxRepo.saveHearing(Engine.route.value.key, null)
        reveal("Hearing match")
        rule.onNodeWithText("Hearing match").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        reveal("Start the test")
        rule.onNodeWithText("Start the test").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        if (to > 0) { rule.onNodeWithText("Start").performClick(); settle() }
        if (to > 1) {
            // some tones are missed for a while, so that the result has a shape
            var n = 0
            while (exists("I hear it") && n < 60) {
                rule.mainClock.advanceTimeBy(2300L * (n % 4))
                if (exists("I hear it")) rule.onNodeWithText("I hear it").performClick()
                settle(); n++
            }
        }
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun hearingIntro() = hearing("hearing-1-intro", 0)
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun hearingTest() = hearing("hearing-2-test", 1)
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun hearingResult() = hearing("hearing-3-result", 2)

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun dockCollapsed() = shot("dock-collapsed", 2, then = {
        rule.onNodeWithContentDescription("Collapse the graph").performClick()
    }, check = { assertEquals(false, Engine.ui.value.dockOpen); rule.onNodeWithContentDescription("Show the graph").assertExists() })

    private fun settingsPage(name: String, page: String) = shot(name, 0, then = {
        save()
        rule.onNodeWithContentDescription("Settings").performClick()
        settle()
        rule.onNodeWithText(page).performClick()
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun settingsApps() = settingsPage("settings-apps", "Apps")
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun settingsAbout() = settingsPage("settings-about", "About and diagnostics")
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun pipelineCapture() = shot("pipeline-capture", 3, then = { everything() }, check = { app.spaceeq.core.FxStatus.clear() })

    // ---- swiping between tabs ----
    private fun drag(node: String, from: Float, to: Float) =
        rule.onNodeWithText(node).performTouchInput { swipe(Offset(centerX + from, centerY), Offset(centerX + to, centerY), 200) }
    private fun settleSwipe() = repeat(3) { shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(500) }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun swipeTurnsThePage() = shot("swipe-to-space", 2, then = {
        drag("Tone effects", 100f, -400f); settleSwipe()
        assertTrue(exists("Space effects")); assertTrue(!exists("Tone effects"))
        drag("Space effects", -50f, 450f); settleSwipe()
        assertTrue(exists("Tone effects")); assertTrue(!exists("Space effects"))
        // a slow, short pull goes back
        rule.onNodeWithText("Tone effects").performTouchInput { swipe(center, center + Offset(-120f, 0f), 2500) }; settleSwipe()
        assertTrue(exists("Tone effects")); assertTrue(!exists("Space effects"))
        drag("Tone effects", 100f, -400f); settleSwipe()
    })

    /** Halfway: both pages are on screen, side by side. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun swipeHalfway() = shot("swipe-halfway", 2, then = {
        rule.onNodeWithText("Tone effects").performTouchInput { down(center); repeat(10) { moveBy(Offset(-38f, 0f)) } }
    }, check = { assertTrue(exists("Tone effects")); assertTrue(exists("Space effects")) })

    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun swipeHalfwayUnfolded() = shot("swipe-halfway-unfolded", 2, then = {
        rule.onNodeWithText("Tone effects").performTouchInput { down(center); repeat(10) { moveBy(Offset(-38f, 0f)) } }
    }, check = { assertTrue(exists("Space effects")) })

    /** A slider keeps its own drag. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun swipeOnSliderMovesTheSlider() = shot("swipe-slider", 2, then = {
        val before = Engine.profile.value.tone.depth
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))[0].performTouchInput { swipe(Offset(width * .7f, centerY), Offset(width * .1f, centerY), 200) }; settleSwipe()
        assertTrue(exists("Tone effects")); assertTrue(!exists("Space effects"))
        assertTrue("$before", Engine.profile.value.tone.depth < before)
    })

    /** The docked graph keeps its drags too. */
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun swipeOnGraphStays() = shot("swipe-graph", 2, then = {
        rule.onNodeWithContentDescription("250 hertz band").performTouchInput { swipe(center, center + Offset(-300f, 0f), 200) }; settleSwipe()
        assertTrue(exists("Tone effects")); assertTrue(!exists("Space effects"))
    })

    private val cue get() = rule.onNodeWithContentDescription("Show rooms and effects")
    private fun cueShown() = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Show rooms and effects")).fetchSemanticsNodes().isNotEmpty()

    /** The cue is on screen, on the first page, clear of the On button. */
    private fun checkCue(label: Boolean) {
        cue.assertIsDisplayed()
        assertEquals(label, exists("Rooms and effects"))
        val c = cue.fetchSemanticsNode().boundsInRoot
        val on = rule.onNodeWithContentDescription("Tone").fetchSemanticsNode().boundsInRoot
        assertTrue("cue $c over On $on", !c.overlaps(on))
        assertTrue("target $c", c.height >= 96f && c.width >= 96f)
    }

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun homeCueAtTheTop() = shot("home-cue-top", 0, check = { checkCue(label = true) })
    @Test @Config(sdk = [37], qualifiers = FOLDED, fontScale = 1.3f) fun homeCueLargeFont() = shot("home-cue-font13", 0, check = { checkCue(label = true) })
    @Test @Config(sdk = [37], qualifiers = "w390dp-h560dp-xhdpi") fun homeCueShortWindow() = shot("home-cue-short", 0, check = { checkCue(label = false) })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun homeCueTap() = shot("home-cue-tapped", 0, then = {
        cue.performClick(); settle()
    }, check = {
        assertTrue("cue still there", !cueShown())
        rule.onNodeWithText("Reverb").assertIsDisplayed()
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun homeCueFromThePad() = shot("home-cue-pad", 0, then = {
        padMode()
        cue.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); settle()
        press(KeyEvent.KEYCODE_DPAD_CENTER); settle()
    }, check = {
        assertTrue("cue still there", !cueShown())
        rule.onNodeWithText("Reverb").assertIsDisplayed()
    })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun homeCueDragScrolls() = shot("home-cue-dragged", 0, then = {
        cue.performTouchInput { swipeUp(startY = centerY, endY = centerY - 600f, durationMillis = 300) }; settle()
    }, check = { assertTrue("cue still there", !cueShown()) })

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun homeCueSwipesSideways() = shot("home-cue-swiped", 0, then = {
        cue.performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX - 500f, centerY), 250) }; settle()
    }, check = {
        rule.onNodeWithContentDescription("Show rooms and effects").assertDoesNotExist()
        assertTrue(exists("Bass"))
    })

    @Test @Config(sdk = [37], qualifiers = "w390dp-h844dp-xxhdpi") fun burstLarge() = shot("home-burst-large", 0, ui = UiSettings(hero = 3))

    // ---- preamp ----
    private fun over(db: Float) { CaptureController.meters.value = CaptureController.meters.value!!.copy(excessDb = db) }
    private fun lower(label: String = "Lower preamp") {
        over(3f); shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText(label).performClick(); over(0f); shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(500)
    }
    private val cut get() = Engine.profile.value.capture

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun preampNotice() = shot("preamp-notice", 2, then = { lower(if (exists("Preamp ↓")) "Preamp ↓" else "Lower preamp") }, check = {
        assertTrue(cut.trimOn); assertTrue("${cut.trimDb}", cut.trimDb <= -3f)
        assertTrue(exists("Undo"))
    })
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun preampAfterwards() = shot("preamp-after", 2, then = { lower(if (exists("Preamp ↓")) "Preamp ↓" else "Lower preamp"); rule.mainClock.advanceTimeBy(9000) }, check = {
        assertTrue(!exists("Undo")); assertTrue(exists("Preamp −3.1 dB"))
    })
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun preampOpensItsCard() = shot("preamp-card", 2, then = {
        lower(if (exists("Preamp ↓")) "Preamp ↓" else "Lower preamp"); rule.mainClock.advanceTimeBy(9000)
        rule.onNodeWithText("Preamp −3.1 dB").performClick()
    }, check = { assertTrue(exists("Lowered to −3.1 dB")) })
    @Test @Config(sdk = [37], qualifiers = UNFOLDED) fun preampNoticeUnfolded() = shot("preamp-notice-unfolded", 4, then = { lower() }, check = {
        assertTrue(exists("Undo")); assertTrue(exists("Lowered to −3.1 dB"))
    })
    @Test @Config(sdk = [37], qualifiers = "w760dp-h427dp-land-xxhdpi") fun preampNoticeHandheld() = shot("preamp-notice-760x427", 4, then = { lower(if (exists("Preamp ↓")) "Preamp ↓" else "Lower preamp") }, check = { assertTrue(exists("Undo")) })
}
