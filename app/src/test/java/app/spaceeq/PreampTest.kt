package app.spaceeq

import app.spaceeq.core.CaptureFx
import org.junit.Assert.*
import org.junit.Test

class PreampTest {
    @Test fun loweringTurnsItOn() {
        val c = CaptureFx().lowered(3f)
        assertTrue(c.trimOn); assertEquals(-3.1f, c.trim, 1e-4f)
        assertEquals(-5.2f, c.lowered(2f).trim, 1e-4f)
        assertEquals(-30f, c.lowered(99f).trim, 0f)
    }
    @Test fun offIsSilentAndLoweringStartsFromWhatIsHeard() {
        val off = CaptureFx(trimDb = -12f, trimOn = false)
        assertEquals(0f, off.trim, 0f)
        assertEquals(-2.1f, off.lowered(2f).trim, 1e-4f)
    }
    @Test fun sliderTurnsItOnButZeroDoesNot() {
        assertTrue(CaptureFx().withTrim(-1f).trimOn); assertFalse(CaptureFx().withTrim(0f).trimOn)
    }
    @Test fun cutsSavedBeforeTheSwitchExistedStayActive() {
        fun load(trim: Double, on: Boolean?): CaptureFx {
            val o = org.json.JSONObject(app.spaceeq.core.ProfileJson.toJson(app.spaceeq.core.Profile()).toString())
            val c = o.getJSONObject("capture").put("trimDb", trim)
            if (on == null) c.remove("trimOn") else c.put("trimOn", on)
            return app.spaceeq.core.ProfileJson.fromJson(o).capture
        }
        assertEquals(-4f, load(-4.0, null).trim, 0f)
        assertFalse(load(0.0, null).trimOn)
        assertEquals(0f, load(-4.0, false).trim, 0f); assertEquals(-4f, load(-4.0, false).trimDb, 0f)
    }
}
