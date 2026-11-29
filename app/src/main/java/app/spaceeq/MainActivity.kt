package app.spaceeq

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import app.spaceeq.core.Engine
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

    override fun onStart() { super.onStart(); Viz.uiVisible = true; Engine.requestPoll() }
    override fun onStop() { Viz.uiVisible = false; super.onStop() }
}
