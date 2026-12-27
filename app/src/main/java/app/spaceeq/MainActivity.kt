package app.spaceeq

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import app.spaceeq.core.Engine
import app.spaceeq.core.GamepadKeys
import app.spaceeq.core.PadAction
import app.spaceeq.ui.CompareHold
import app.spaceeq.ui.PadTabs
import app.spaceeq.core.Viz
import app.spaceeq.service.SpaceService
import app.spaceeq.ui.SpaceEqRoot

class MainActivity : ComponentActivity() {
    private val fixSignal = mutableIntStateOf(0)
    private val startTab = mutableIntStateOf(0)
    private val notif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching { SpaceService.startFromUi(this) }
        handle(intent)
        setContent { SpaceEqRoot({ notif.launch(Manifest.permission.POST_NOTIFICATIONS) }, startTab.intValue, fixSignal.intValue) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        if (i?.getBooleanExtra(SpaceService.EXTRA_FIX, false) == true) { startTab.intValue = 3; fixSignal.intValue++ }
    }

    /** Gamepad buttons; directions go straight to the focus system. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val first = down && event.repeatCount == 0
        return when (GamepadKeys.action(event.keyCode)) {
            PadAction.ACTIVATE -> super.dispatchKeyEvent(event.withCode(KeyEvent.KEYCODE_DPAD_CENTER))
            PadAction.BACK -> super.dispatchKeyEvent(event.withCode(KeyEvent.KEYCODE_BACK))
            PadAction.PREV_TAB -> { if (first) PadTabs.step?.invoke(-1); true }
            PadAction.NEXT_TAB -> { if (first) PadTabs.step?.invoke(1); true }
            PadAction.HOLD_ORIGINAL -> { if (first) CompareHold.set(true) else if (!down) CompareHold.set(false); true }
            null -> super.dispatchKeyEvent(event)
        }
    }

    private fun KeyEvent.withCode(code: Int) = KeyEvent(downTime, eventTime, action, code, repeatCount, metaState, deviceId, 0, flags, source)

    // a release that happens elsewhere never arrives here
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) CompareHold.set(false)
    }

    override fun onPause() { CompareHold.set(false); super.onPause() }

    override fun onStart() { super.onStart(); Viz.uiVisible = true; Engine.requestPoll() }
    override fun onStop() { Viz.uiVisible = false; super.onStop() }
}
