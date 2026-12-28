package app.spaceeq.core

import android.view.KeyEvent

enum class PadAction { ACTIVATE, BACK, PREV_TAB, NEXT_TAB, HOLD_ORIGINAL }

/** What a key does on the focused graph. */
enum class GraphKey { ENTER, LEAVE, PREV_POINT, NEXT_POINT, GAIN_UP, GAIN_DOWN, FREQ_UP, FREQ_DOWN, WIDER, NARROWER, SWALLOW, PASS }

/** Key mapping for gamepads and D-pads. Directions are left to the focus system. */
object GamepadKeys {
    const val GAIN_STEP = .5f

    fun action(keyCode: Int): PadAction? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> PadAction.ACTIVATE
        KeyEvent.KEYCODE_BUTTON_B -> PadAction.BACK
        KeyEvent.KEYCODE_BUTTON_L1 -> PadAction.PREV_TAB
        KeyEvent.KEYCODE_BUTTON_R1 -> PadAction.NEXT_TAB
        KeyEvent.KEYCODE_BUTTON_X -> PadAction.HOLD_ORIGINAL
        else -> null
    }

    private fun activates(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A
    private fun leaves(k: Int) = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE || k == KeyEvent.KEYCODE_BUTTON_B

    fun graph(editing: Boolean, keyCode: Int): GraphKey = when {
        !editing -> if (activates(keyCode)) GraphKey.ENTER else GraphKey.PASS
        leaves(keyCode) -> GraphKey.LEAVE
        keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> GraphKey.PREV_POINT
        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> GraphKey.NEXT_POINT
        keyCode == KeyEvent.KEYCODE_DPAD_UP -> GraphKey.GAIN_UP
        keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> GraphKey.GAIN_DOWN
        activates(keyCode) -> GraphKey.SWALLOW
        else -> GraphKey.PASS
    }

    /** Parametric editing: the directions move the point, L2 and R2 change its width, Y (or A) steps to the next one. */
    fun parametric(editing: Boolean, keyCode: Int): GraphKey = when {
        !editing -> graph(false, keyCode)
        leaves(keyCode) -> GraphKey.LEAVE
        keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> GraphKey.FREQ_DOWN
        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> GraphKey.FREQ_UP
        keyCode == KeyEvent.KEYCODE_DPAD_UP -> GraphKey.GAIN_UP
        keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> GraphKey.GAIN_DOWN
        keyCode == KeyEvent.KEYCODE_BUTTON_L2 -> GraphKey.NARROWER
        keyCode == KeyEvent.KEYCODE_BUTTON_R2 -> GraphKey.WIDER
        keyCode == KeyEvent.KEYCODE_BUTTON_Y || activates(keyCode) -> GraphKey.NEXT_POINT
        else -> GraphKey.PASS
    }

    /** The tab [delta] places along [order] from [current], wrapping. */
    fun tab(order: List<Int>, current: Int, delta: Int): Int = order[Math.floorMod(order.indexOf(current).coerceAtLeast(0) + delta, order.size)]
}
