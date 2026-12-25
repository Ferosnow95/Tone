package app.spaceeq.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color as AColor
import android.media.audiofx.AudioEffect
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.spaceeq.MainActivity
import app.spaceeq.R
import app.spaceeq.capture.CaptureController
import app.spaceeq.core.Engine
import app.spaceeq.core.SPACE_PRESETS
import app.spaceeq.core.Viz
import app.spaceeq.ui.Accents
import app.spaceeq.ui.CookieShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class SpaceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private var lastKey = ""

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val open = i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
            Engine.onSessionBroadcast(open, i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "unknown", i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1))
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Tone", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        promote()
        ContextCompat.registerReceiver(
            this, sessionReceiver,
            IntentFilter().apply {
                addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        Engine.start(); Viz.start()
        CaptureController.start(this)
        running = true
        scope.launch {
            combine(Engine.enabled, Engine.profile, Engine.currentApp, Engine.conflicts, Engine.playing) { _, _, _, _, _ -> }.collect { trigger.trySend(Unit) }
        }
        scope.launch { Engine.route.collect { trigger.trySend(Unit) } }
        scope.launch { while (true) { delay(1000); if (Engine.enabled.value && Engine.playing.value) trigger.trySend(Unit) } }
        scope.launch { for (u in trigger) { render(); delay(250) } }
    }

    /** mediaPlayback normally; the boot-time start is refused for that type on Android 15+, so fall back. */
    private fun promote() {
        val n = build()
        runCatching { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
            .recoverCatching { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
    }

    private fun pi(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, SpaceService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun render() {
        val n = build()
        getSystemService(NotificationManager::class.java).notify(ID, n)
    }

    private fun label(pkg: String?) = when (pkg) {
        null -> null
        "com.spotify.music" -> "Spotify"
        "com.google.android.youtube", "app.morphe.android.youtube" -> "YouTube"
        else -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
    }

    private fun build(): Notification {
        val on = Engine.enabled.value
        val prof = Engine.profile.value
        val app = Engine.currentApp.value
        val conflict = Engine.conflicts.value.firstOrNull()
        val playing = Engine.playing.value && on
        val accent = when { conflict != null -> Accents.WARNING; !on -> Accents.NEUTRAL; else -> Accents.forPackage(this, app) }
        val appLabel = label(app)
        val title = when {
            conflict != null -> "Blocked by ${label(conflict.holderPkg) ?: conflict.holderPkg}"
            !on -> "Tone is off"
            else -> listOfNotNull("${prof.space.presetLabel} · ${prof.space.amount}%", appLabel).joinToString(" · ")
        }
        val text = when {
            conflict != null -> "Can't take control of ${label(conflict.targetPkg) ?: conflict.targetPkg}'s audio. Tap Fix."
            else -> "${Engine.route.value.cls.label} · ${Engine.route.value.name}"
        }
        val level = Viz.frame.value.rms
        val b = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setLargeIcon(CookieShape.bitmap(160, AColor.argb(255, (accent.primary.red * 255).toInt(), (accent.primary.green * 255).toInt(), (accent.primary.blue * 255).toInt()), level, !playing))
            .setColor(AColor.argb(255, (accent.container.red * 255).toInt(), (accent.container.green * 255).toInt(), (accent.container.blue * 255).toInt()))
            .setColorized(true).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        if (conflict != null) {
            b.addAction(0, "Fix", PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).putExtra(EXTRA_FIX, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            b.addAction(0, if (on) "Off" else "On", pi(ACTION_TOGGLE, 1))
        } else {
            b.addAction(0, if (on) "Off" else "On", pi(ACTION_TOGGLE, 1))
            b.addAction(0, "Next preset", pi(ACTION_NEXT, 2))
            b.addAction(0, "Space −", pi(ACTION_MINUS, 3))
            b.addAction(0, "Space +", pi(ACTION_PLUS, 4))
        }
        return b.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Engine.setEnabled(!Engine.enabled.value)
            ACTION_NEXT -> Engine.updateProfile { p ->
                val i = SPACE_PRESETS.indexOfFirst { it.id == p.space.presetId }
                p.copy(space = p.space.withPreset(SPACE_PRESETS[(i + 1) % SPACE_PRESETS.size]))
            }
            ACTION_MINUS -> Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = (p.space.amount - 5).coerceIn(0, 100))) }
            ACTION_PLUS -> Engine.updateProfile { p -> p.copy(space = p.space.copy(amount = (p.space.amount + 5).coerceIn(0, 100))) }
            ACTION_PROMOTE -> promote()
        }
        trigger.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        CaptureController.shutdown()
        runCatching { unregisterReceiver(sessionReceiver) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CH = "space_eq"
        const val ID = 1
        const val EXTRA_FIX = "fix"
        const val ACTION_TOGGLE = "app.spaceeq.TOGGLE"
        const val ACTION_NEXT = "app.spaceeq.NEXT"
        const val ACTION_MINUS = "app.spaceeq.MINUS"
        const val ACTION_PLUS = "app.spaceeq.PLUS"
        const val ACTION_PROMOTE = "app.spaceeq.PROMOTE"
        @Volatile var running = false

        fun start(c: Context) { ContextCompat.startForegroundService(c, Intent(c, SpaceService::class.java)) }
        /** Start from the foreground UI: also upgrades a boot-time service to the media playback type. */
        fun startFromUi(c: Context) { ContextCompat.startForegroundService(c, Intent(c, SpaceService::class.java).setAction(ACTION_PROMOTE)) }
    }
}
