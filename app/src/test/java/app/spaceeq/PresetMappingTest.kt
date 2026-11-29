package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test

class PresetMappingTest {
    @Test fun everyRoomPresetMapsInsideEffectRanges() {
        for (r in RoomPreset.entries) for (amount in listOf(0f, .25f, .68f, 1f))
            assertTrue("${r.label} @ $amount", ReverbMath.inRange(ReverbMath.toParams(r.controls, amount)))
    }

    @Test fun decayGrowsWithRoomSize() {
        val d = listOf(RoomPreset.SMALL_ROOM, RoomPreset.STUDIO, RoomPreset.HALL, RoomPreset.LARGE_HALL, RoomPreset.CATHEDRAL).map { ReverbMath.toParams(it.controls, 1f).decayMs }
        assertEquals(d.sorted(), d)
        assertTrue(d.last() > 5000)
        assertTrue(d.first() < 1000)
    }

    @Test fun hallIsAboutTwoAndAHalfSeconds() {
        val ms = ReverbMath.toParams(RoomPreset.HALL.controls, 1f).decayMs
        assertTrue("hall decay $ms", ms in 2000..3200)
    }

    @Test fun decayCurveEndpoints() {
        assertEquals(300, ReverbMath.decayMs(0f))
        assertEquals(9000, ReverbMath.decayMs(1f))
        assertEquals(300, ReverbMath.decayMs(-5f))
    }

    @Test fun spaceAmountScalesWetAndVirtualizerTogether() {
        val c = RoomPreset.HALL.controls
        val full = ReverbMath.toParams(c, 1f); val half = ReverbMath.toParams(c, .5f); val none = ReverbMath.toParams(c, 0f)
        assertTrue(full.reverbMb > half.reverbMb)
        assertEquals(ReverbMath.OFF_MB, none.reverbMb)
        assertEquals(850, VirtMath.toParams(VirtMode.HEADPHONES, .85f, 1f)!!.strength)
        assertEquals(425, VirtMath.toParams(VirtMode.HEADPHONES, .85f, .5f)!!.strength)
        assertNull(VirtMath.toParams(VirtMode.HEADPHONES, .85f, 0f))
    }

    @Test fun wetCurve() {
        assertEquals(0, ReverbMath.wetMb(1f))
        assertEquals(ReverbMath.OFF_MB, ReverbMath.wetMb(0f))
        assertTrue(ReverbMath.wetMb(.5f) in -1200..-800)
        assertEquals(-10f, ReverbMath.wetDb(.5f), 0.5f)
    }

    @Test fun virtualizerModes() {
        assertTrue(VirtMath.toParams(VirtMode.HEADPHONES, 1f, 1f)!!.binaural)
        assertFalse(VirtMath.toParams(VirtMode.SPEAKER, 1f, 1f)!!.binaural)
        assertNull(VirtMath.toParams(VirtMode.OFF, 1f, 1f))
    }

    @Test fun damplingDarkensTheTail() {
        val bright = ReverbMath.toParams(RoomPreset.PLATE.controls.copy(damping = 0f), 1f)
        val dark = ReverbMath.toParams(RoomPreset.PLATE.controls.copy(damping = 1f), 1f)
        assertTrue(dark.roomHfMb < bright.roomHfMb)
        assertTrue(dark.decayHfRatio < bright.decayHfRatio)
    }

    @Test fun preDelayStaysUnderTheEffectLimit() {
        assertEquals(100, ReverbMath.toParams(RoomPreset.HALL.controls.copy(preDelay = 1f), 1f).reverbDelayMs)
        assertEquals(0, ReverbMath.toParams(RoomPreset.HALL.controls.copy(preDelay = 0f), 1f).reverbDelayMs)
    }

    @Test fun spacePresetsAreDistinctAndValid() {
        assertEquals(listOf("Intimate", "Studio", "Concert hall", "Open air"), SPACE_PRESETS.map { it.label })
        for (p in SPACE_PRESETS) assertTrue(p.amount in 0..100 && ReverbMath.inRange(ReverbMath.toParams(p.controls, p.amount / 100f)))
        val s = SpaceConfig().withPreset(SPACE_PRESETS[2])
        assertEquals("Concert hall", s.presetLabel); assertEquals(68, s.amount)
        assertEquals("Custom", s.custom().presetLabel)
    }

    @Test fun planFromProfile() {
        val plan = EffectPlan.build(Profile())
        assertNotNull(plan.reverb); assertNotNull(plan.virt)
        assertTrue(plan.limiter); assertEquals(0f, plan.preampDb, 0f)
        assertEquals(10, plan.eqGains.size); assertEquals(300, plan.loudnessMb)
        val off = EffectPlan.build(Profile(SpaceConfig(amount = 0), ToneConfig(loudness = 0)))
        assertNull(off.reverb); assertNull(off.virt); assertNull(off.loudnessMb)
        val noLimiter = EffectPlan.build(Profile(tone = ToneConfig(limiter = false, bass = 100)))
        assertTrue(noLimiter.preampDb < 0f)
    }

    @Test fun reverbWireFormat() {
        val w = ReverbWire.writes(ReverbMath.toParams(RoomPreset.HALL.controls, 1f))
        assertEquals(10, w.size)
        assertEquals((0..9).toList(), w.map { java.nio.ByteBuffer.wrap(it.first).order(java.nio.ByteOrder.nativeOrder()).int })
        val sizes = w.map { it.second.size }
        assertEquals(listOf(2, 2, 4, 2, 2, 4, 2, 4, 2, 2), sizes)
    }

    @Test fun profileJsonRoundTrip() {
        val p = Profile(
            SpaceConfig(RoomPreset.CATHEDRAL, RoomPreset.CATHEDRAL.controls.copy(wet = .33f), VirtMode.SPEAKER, .4f, 21, null),
            ToneConfig(EqShape.CUSTOM, EqShape.U, 55, List(10) { it - 4.5f }, 12, 77, false),
        )
        val back = ProfileJson.fromJson(org.json.JSONObject(ProfileJson.toJson(p).toString()))
        assertEquals(p.space.room, back.space.room); assertEquals(p.space.virtMode, back.space.virtMode)
        assertEquals(.33f, back.space.controls.wet, 1e-4f); assertNull(back.space.presetId); assertEquals(21, back.space.amount)
        assertEquals(p.tone.gains, back.tone.gains); assertEquals(EqShape.U, back.tone.base); assertFalse(back.tone.limiter)
    }

    @Test fun brokenJsonFallsBackToDefaults() {
        val back = ProfileJson.fromJson(org.json.JSONObject("{\"gains\":[1,2],\"amount\":999,\"room\":\"nope\"}"))
        assertEquals(100, back.space.amount); assertEquals(RoomPreset.HALL, back.space.room); assertEquals(10, back.tone.gains.size)
    }
}
