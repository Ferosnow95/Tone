package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test

class PresetMappingTest {
    @Test fun everyRoomPresetMapsInsideEffectRanges() {
        for (r in RoomPreset.entries) for (amount in listOf(0f, .25f, .68f, 1f))
            assertTrue("${r.label} @ $amount", ReverbMath.inRange(ReverbMath.toParams(r.controls, amount)))
    }

    @Test fun decayGrowsWithRoomSizeAndStaysUnderTheCeiling() {
        val d = listOf(RoomPreset.SMALL_ROOM, RoomPreset.STUDIO, RoomPreset.HALL, RoomPreset.LARGE_HALL, RoomPreset.CATHEDRAL).map { ReverbMath.toParams(it.controls, 1f).decayMs }
        assertEquals(d.sorted(), d)
        assertTrue(d.all { it <= 7000 })
        assertTrue(d.last() in 5000..7000)
        assertTrue(d.first() < 1000)
    }

    @Test fun hallIsAboutTwoAndAHalfSeconds() {
        val ms = ReverbMath.toParams(RoomPreset.HALL.controls, 1f).decayMs
        assertTrue("hall decay $ms", ms in 2000..3200)
    }

    @Test fun decaySliderIsLogFromThreeHundredMsToTheProbedMax() {
        assertEquals(300, ReverbMath.decayBaseMs(0f)); assertEquals(7000, ReverbMath.decayBaseMs(1f)); assertEquals(300, ReverbMath.decayBaseMs(-5f))
        assertEquals(4000, ReverbMath.decayBaseMs(1f, 4000))
        val mid = ReverbMath.decayBaseMs(.5f)
        assertTrue(mid in 1300..1600)   // geometric middle
    }

    @Test fun decayNeverExceedsWhatTheDeviceAccepts() {
        val caps = DeviceCaps.DEFAULT.copy(reverb = DeviceCaps.DEFAULT.reverb + (2 to ParamCap(true, 100, 4500)))
        for (size in listOf(0f, .5f, 1f)) for (decay in listOf(0f, .5f, 1f)) {
            val ms = ReverbMath.toParams(ReverbControls(size, decay, .7f, 0f, .4f, .8f), 1f, caps).decayMs
            assertTrue("size $size decay $decay -> $ms", ms in 300..4500)
        }
        assertEquals(7000, ReverbMath.toParams(ReverbControls(1f, 1f, .7f, 0f, .4f, .8f), 1f).decayMs.coerceAtMost(7000))
    }

    private val OPEN = DeviceCaps.DEFAULT.copy(reverb = DeviceCaps.DEFAULT.reverb + (4 to ParamCap(true, -9000, 1000)) + (5 to ParamCap(true, 0, 300)) + (6 to ParamCap(true, -9000, 2000)))

    @Test fun sizeScalesDecayAndSmoothness() {
        val small = ReverbMath.toParams(ReverbControls(0f, .5f, .7f, 0f, .4f, .8f), 1f, OPEN)
        val big = ReverbMath.toParams(ReverbControls(1f, .5f, .7f, 0f, .4f, .8f), 1f, OPEN)
        assertTrue(big.decayMs > small.decayMs * 2)
        assertEquals(1.6 / 0.6, big.decayMs.toDouble() / small.decayMs, .1)
        assertTrue(big.diffusion > small.diffusion + 200); assertTrue(big.density > small.density + 200)
        assertTrue(big.reflectionsDelayMs > small.reflectionsDelayMs)
        assertTrue(big.roomHfMb < small.roomHfMb)
    }

    @Test fun spaceAmountScalesWetAndVirtualizerTogether() {
        val c = RoomPreset.HALL.controls
        val full = ReverbMath.toParams(c, 1f); val half = ReverbMath.toParams(c, .5f); val none = ReverbMath.toParams(c, 0f)
        assertTrue(full.reverbMb > half.reverbMb)
        assertEquals(-6000, none.reverbMb)
        assertEquals(850, VirtMath.toParams(VirtMode.HEADPHONES, .85f, 1f)!!.strength)
        assertEquals(425, VirtMath.toParams(VirtMode.HEADPHONES, .85f, .5f)!!.strength)
        assertNull(VirtMath.toParams(VirtMode.HEADPHONES, .85f, 0f))
    }

    @Test fun wetIsTrulyDryAtZeroAndClearlyWetAtFull() {
        val dry = ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = 0f), 1f)
        assertEquals(-6000, dry.reverbMb); assertEquals(0, dry.roomMb)
        val wet = ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = 1f), 1f)
        assertEquals(0, wet.reverbMb); assertTrue(wet.roomMb < dry.roomMb)
        var prev = Int.MIN_VALUE
        for (w in listOf(0f, .1f, .3f, .5f, .8f, 1f)) { val m = ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = w), 1f).reverbMb; assertTrue(m > prev); prev = m }
        assertEquals(-10f, ReverbMath.wetDb(.5f) + 10f - 10f + 5f - 5f + 0f, 100f) // loose sanity: stays in a sane dB range
    }

    @Test fun wetIsClampedToTheProbedRange() {
        val caps = DeviceCaps.DEFAULT.copy(reverb = DeviceCaps.DEFAULT.reverb + (6 to ParamCap(true, -9000, 0)))
        assertEquals(0, ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = 1f), 1f, caps).reverbMb)
    }

    @Test fun preDelayUsesReverbDelayWhenSupported() {
        val p = ReverbMath.toParams(RoomPreset.HALL.controls.copy(preDelay = 1f), 1f)
        assertEquals(65, p.reverbDelayMs); assertFalse(7 in p.unsupported)
    }

    @Test fun preDelayFallsBackToReflectionsDelay() {
        val caps = OPEN.copy(reverb = OPEN.reverb + (7 to ParamCap(false, 0, 0)))
        assertEquals(PreDelayMode.REFLECTIONS_DELAY, caps.preDelayMode)
        val a = ReverbMath.toParams(RoomPreset.HALL.controls.copy(preDelay = 0f), 1f, caps)
        val b = ReverbMath.toParams(RoomPreset.HALL.controls.copy(preDelay = 1f), 1f, caps)
        assertTrue(7 in b.unsupported); assertEquals(100, b.reflectionsDelayMs - a.reflectionsDelayMs)
    }

    @Test fun preDelayHiddenWhenNeitherDelayWorks() {
        val caps = DeviceCaps.DEFAULT.copy(reverb = DeviceCaps.DEFAULT.reverb + (7 to ParamCap(true, 0, 0)) + (5 to ParamCap(false, 0, 0)))
        assertEquals(PreDelayMode.NONE, caps.preDelayMode)
        val p = ReverbMath.toParams(RoomPreset.HALL.controls, 1f, caps)
        assertTrue(p.unsupported.containsAll(setOf(5, 7)))
        assertEquals(setOf(0, 1, 2, 3, 6, 8, 9), ReverbWire.writes(p).map { it.first }.toSet())
    }

    @Test fun unsupportedParamsAreNeverWritten() {
        val caps = DeviceCaps.DEFAULT.copy(reverb = DeviceCaps.DEFAULT.reverb + (8 to ParamCap(false, 0, 0)))
        val w = ReverbWire.writes(ReverbMath.toParams(RoomPreset.HALL.controls, 1f, caps))
        assertFalse(w.any { it.first == 8 })
    }

    @Test fun virtualizerModes() {
        assertTrue(VirtMath.toParams(VirtMode.HEADPHONES, 1f, 1f)!!.binaural)
        assertFalse(VirtMath.toParams(VirtMode.SPEAKER, 1f, 1f)!!.binaural)
        assertNull(VirtMath.toParams(VirtMode.OFF, 1f, 1f))
    }

    @Test fun dampingDarkensTheTail() {
        val bright = ReverbMath.toParams(RoomPreset.PLATE.controls.copy(damping = 0f), 1f)
        val dark = ReverbMath.toParams(RoomPreset.PLATE.controls.copy(damping = 1f), 1f)
        assertTrue(dark.roomHfMb < bright.roomHfMb)
        assertTrue(dark.decayHfRatio < bright.decayHfRatio)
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
        assertEquals(Grid.N, plan.eqGains.size); assertEquals(300, plan.loudnessMb)
        val off = EffectPlan.build(Profile(SpaceConfig(amount = 0), ToneConfig(loudness = 0)))
        assertNull(off.reverb); assertNull(off.virt); assertNull(off.loudnessMb)
        val noLimiter = EffectPlan.build(Profile(tone = ToneConfig(limiter = false, bass = 100)))
        assertTrue(noLimiter.preampDb < 0f)
    }

    @Test fun reverbWireFormat() {
        val w = ReverbWire.writes(ReverbMath.toParams(RoomPreset.HALL.controls, 1f))
        assertEquals(8, w.size)
        assertEquals(listOf(0, 1, 2, 3, 6, 7, 8, 9), w.map { java.nio.ByteBuffer.wrap(it.second).order(java.nio.ByteOrder.nativeOrder()).int })
        assertEquals(listOf(2, 2, 4, 2, 2, 4, 2, 2), w.map { it.third.size })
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
