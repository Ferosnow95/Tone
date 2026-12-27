package app.spaceeq

import android.view.KeyEvent
import app.spaceeq.core.GamepadKeys
import app.spaceeq.core.GraphKey
import app.spaceeq.core.LayoutKind
import app.spaceeq.core.Layouts
import app.spaceeq.core.PadAction
import app.spaceeq.core.SamsungInfo
import app.spaceeq.core.VizMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Ui0311Test {
    @Test fun layoutByWindowSize() {
        assertEquals(LayoutKind.FOLDED, Layouts.of(390f, 844f))
        assertEquals(LayoutKind.WIDE, Layouts.of(900f, 800f))
        for (w in listOf(700f, 760f, 960f)) for (h in listOf(400f, 427f, 540f)) assertEquals("$w x $h", LayoutKind.COMPACT, Layouts.of(w, h))
        assertEquals(LayoutKind.COMPACT, Layouts.of(844f, 390f))
        assertEquals(LayoutKind.WIDE, Layouts.of(960f, 600f))
        // tall windows stay as they were, however short of 560 a narrow one is
        assertEquals(LayoutKind.WIDE, Layouts.of(600f, 960f))
        assertEquals(LayoutKind.FOLDED, Layouts.of(560f, 400f))
    }

    @Test fun stripGivesWayBeforeTheGraph() {
        assertEquals(44f, Layouts.stripHeight(300f, 1f), 0f)
        assertEquals(72f, Layouts.stripHeight(520f, 1f), 0f)
        assertTrue(Layouts.stripHeight(345f, 1.3f) < Layouts.stripHeight(345f, 1f))
    }

    @Test fun dragIsAbsoluteAndClamped() {
        assertEquals(0, VizMath.amountAt(-20f, 300f))
        assertEquals(50, VizMath.amountAt(150f, 300f))
        assertEquals(100, VizMath.amountAt(320f, 300f))
        assertEquals(0, VizMath.amountAt(10f, 0f))
        assertEquals(0, VizMath.step(1, -1))
        assertEquals(100, VizMath.step(99, 1))
        assertEquals(37, VizMath.step(35, 1))
    }

    @Test fun bars() {
        assertEquals(1f, VizMath.barAlpha(0, 36, 50), 0f)
        assertEquals(1f, VizMath.barAlpha(17, 36, 50), 0f)
        assertEquals(.2f, VizMath.barAlpha(18, 36, 50), 1e-4f)
        assertEquals(.2f, VizMath.barAlpha(0, 36, 0), 1e-4f)
        assertEquals(100f, VizMath.barHeight(1f, true, 100f, 5f), 0f)
        assertEquals(5f, VizMath.barHeight(0f, true, 100f, 5f), 0f)
        assertEquals(5f, VizMath.barHeight(1f, false, 100f, 5f), 0f)
        assertEquals(0, VizMath.band(0, 36, 56))
        assertEquals(54, VizMath.band(35, 36, 56))
    }

    @Test fun padButtons() {
        assertEquals(PadAction.ACTIVATE, GamepadKeys.action(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(PadAction.BACK, GamepadKeys.action(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(PadAction.PREV_TAB, GamepadKeys.action(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(PadAction.NEXT_TAB, GamepadKeys.action(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(PadAction.HOLD_ORIGINAL, GamepadKeys.action(KeyEvent.KEYCODE_BUTTON_X))
        assertNull(GamepadKeys.action(KeyEvent.KEYCODE_DPAD_LEFT))
        val order = listOf(0, 2, 1, 3)
        assertEquals(2, GamepadKeys.tab(order, 0, 1))
        assertEquals(3, GamepadKeys.tab(order, 0, -1))
        assertEquals(0, GamepadKeys.tab(order, 3, 1))
    }

    @Test fun graphKeys() {
        assertEquals(GraphKey.ENTER, GamepadKeys.graph(false, KeyEvent.KEYCODE_DPAD_CENTER))
        for (k in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BACK)) assertEquals(GraphKey.PASS, GamepadKeys.graph(false, k))
        assertEquals(GraphKey.PREV_POINT, GamepadKeys.graph(true, KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(GraphKey.NEXT_POINT, GamepadKeys.graph(true, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(GraphKey.GAIN_UP, GamepadKeys.graph(true, KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(GraphKey.GAIN_DOWN, GamepadKeys.graph(true, KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(GraphKey.LEAVE, GamepadKeys.graph(true, KeyEvent.KEYCODE_BACK))
        assertEquals(GraphKey.LEAVE, GamepadKeys.graph(true, KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(.5f, GamepadKeys.GAIN_STEP, 0f)
    }

    @Test fun samsungRowNeedsSamsungData() {
        assertNull(SamsungInfo(null, null, null).line())
        assertNull(SamsungInfo(null, false, null).line())
        assertEquals("SoundAlive active", SamsungInfo(null, true, null).line())
        assertEquals("Dolby Atmos off · SoundAlive idle", SamsungInfo(false, false, null).line())
    }
}
