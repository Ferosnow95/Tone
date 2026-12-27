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
    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedToneEnd() = shot("folded-tone-end", 2) {
        repeat(12) {
            rule.onRoot().performTouchInput { swipeUp(startY = height * .42f, endY = height * .1f, durationMillis = 200) }
            rule.mainClock.advanceTimeBy(1500)
        }
        rule.onNodeWithContentDescription("250 hertz band").performTouchInput { click() }
    }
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

    @Test @Config(sdk = [37], qualifiers = FOLDED) fun foldedSettings() = shot("folded-settings", 0) { rule.onNodeWithContentDescription("Settings").performClick() }
    @Test @Config(sdk = [37], qualifiers = "w844dp-h390dp-land-xhdpi") fun landscape() = shot("landscape-tone", 2)
}
