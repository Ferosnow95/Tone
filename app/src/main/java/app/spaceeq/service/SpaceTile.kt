package app.spaceeq.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.spaceeq.MainActivity
import app.spaceeq.core.Engine

class SpaceTile : TileService() {
    override fun onStartListening() = refresh()

    private fun refresh() {
        val t = qsTile ?: return
        val on = Engine.enabled.value
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Space EQ"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "On" else "Off"
        t.updateTile()
    }

    @Suppress("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val turnOn = !Engine.enabled.value
        Engine.setEnabled(turnOn)
        refresh()
        if (turnOn && !SpaceService.running) {
            runCatching { SpaceService.start(this) }.onFailure {
                val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
                else startActivityAndCollapse(i)
            }
        }
    }
}
