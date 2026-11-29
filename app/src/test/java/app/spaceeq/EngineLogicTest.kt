package app.spaceeq

import app.spaceeq.core.*
import app.spaceeq.ui.Accents
import org.junit.Assert.*
import org.junit.Test

class EngineLogicTest {
    private val real by lazy { Parsers.parseAudioFlinger(javaClass.classLoader!!.getResource("real_flinger.txt")!!.readText()) }

    @Test fun realDumpEffectChecks() {
        val dp = real.effects.first { it.session == 134689 && it.name == "DynamicsProcessing" }
        val mine = Verify.check(real, dp.id!!, 27040)
        assertTrue(mine.present); assertTrue(mine.weHaveControl); assertEquals(true, mine.enabled)
        val other = Verify.check(real, dp.id!!, 24905)
        assertFalse(other.weHaveControl); assertEquals(27040, other.holderPid)
        assertFalse(Verify.check(real, 99999, 1).present)
    }

    @Test fun holderNameUsesGlobalSessionRefs() {
        assertEquals("com.hapibits.soundlift", Verify.holderName(real, 27040) { null })
        assertEquals("fallback.pkg", Verify.holderName(real, 123456) { "fallback.pkg" })
        assertEquals("pid 123456", Verify.holderName(real, 123456) { null })
    }

    @Test fun fingerprintOfAnActiveSession() {
        val fp = FingerprintParse.forSession(real, 134689)
        assertNotNull(fp)
        assertEquals(28061, fp!!.trackId)
        assertNotNull(fp.thread)
        assertNull(FingerprintParse.forSession(real, 424242))
    }

    @Test fun samsungState() {
        val s = SamsungParse.fromFlinger("CoreFx Setting Values:\nmUpscalerSetting=0\nmDsEnable=1\nmDsProfile=2\nmDlbContentProcEnabled=0\n")
        assertEquals(true, s.dolby); assertEquals(2, s.dolbyProfile); assertEquals(0, s.upscaler); assertEquals(false, s.contentProc)
        assertNull(SamsungParse.fromFlinger("nothing here").dolby)
        assertEquals(true, SamsungParse.fromFlinger(javaClass.classLoader!!.getResource("real_flinger.txt")!!.readText()).dolby)
    }

    @Test fun fingerprintEqualityDetectsAHop() {
        assertNotEquals(Fingerprint("AudioOut_1435", 7, 44100), Fingerprint("AudioOut_15", 7, 44100))
        assertEquals(Fingerprint("AudioOut_15", 7, 44100), Fingerprint("AudioOut_15", 7, 44100))
    }

    @Test fun logRingBufferKeepsTheNewest() {
        ReassertLog.clear()
        repeat(450) { ReassertLog.add("reassert", 1, "com.spotify.music", "r$it") }
        val e = ReassertLog.entries.value
        assertEquals(400, e.size); assertEquals("r449", e.last().reason); assertEquals("r50", e.first().reason)
        assertTrue(ReassertLog.export().contains("r449"))
        ReassertLog.clear()
    }

    @Test fun accentsNeverGoPurple() {
        for (h in 0..359) { val m = Accents.remapHue(h.toFloat()); assertFalse("hue $h -> $m", m in 255f..325f) }
        assertEquals(120f, Accents.remapHue(120f), 0f)
        val c = Accents.fromHue(140f)
        assertTrue(c.primary.green > c.primary.red)
        assertTrue(c.bg.green < .1f)
    }
}
