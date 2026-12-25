package app.spaceeq

import app.spaceeq.core.AppChoice
import app.spaceeq.core.AppPolicy
import app.spaceeq.core.Envelope
import app.spaceeq.core.UiSettings
import org.junit.Assert.*
import org.junit.Test

class Policy03Test {
    @Test fun communicationDefaultsOff() {
        assertTrue(AppPolicy.defaultOn("com.spotify.music", "USAGE_MEDIA"))
        assertFalse(AppPolicy.defaultOn("com.spotify.music", "USAGE_VOICE_COMMUNICATION"))
        assertFalse(AppPolicy.defaultOn("com.x", "USAGE_NOTIFICATION_RINGTONE"))
        assertFalse(AppPolicy.defaultOn("com.whatsapp", "USAGE_MEDIA"))
    }

    @Test fun overridesWin() {
        assertTrue(AppPolicy.allowed("com.whatsapp", mapOf("com.whatsapp" to AppChoice.AUTO_ALLOWED)))
        assertFalse(AppPolicy.allowed("com.spotify.music", mapOf("com.spotify.music" to AppChoice.OFF), "USAGE_MEDIA"))
        val m = mapOf("a" to AppChoice.CAPTURE, "b" to AppChoice.OFF)
        assertEquals(m, AppPolicy.overridesFromJson(AppPolicy.overridesToJson(m)))
    }

    @Test fun uiSettingsRoundTripAndDefaults() {
        val d = UiSettings()
        assertEquals(0, d.motion); assertTrue(d.matchApp); assertEquals(1f, d.size, 0f)
        val u = d.copy(motion = 2, indicator = 3, theme = "ocean", reduceMotion = true, speed = .7f)
        assertEquals(u, UiSettings.fromJson(u.toJson()))
        assertEquals(0f, u.amplitude, 0f)
        assertEquals("graphite", UiSettings.fromJson("{\"theme\":\"nope\"}").theme)
        assertEquals(UiSettings(), UiSettings.fromJson("garbage"))
    }

    @Test fun envelopeAttackFasterThanRelease() {
        val up = Envelope.step(0f, 1f, .05f, .18f, .45f)
        val down = 1f - Envelope.step(1f, 0f, .05f, .18f, .45f)
        assertTrue(up > down && up < 1f)
    }
}
