package app.spaceeq.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.spaceeq.core.Prefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Prefs(c).autostart) runCatching { SpaceService.start(c) }
    }
}
