package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test

class CapsAndSwitchTest {
    @Test fun capSearchFindsTheAcceptedInterval() {
        val r = CapSearch.range(1000, 100, 20000) { it in 100..7000 }
        assertEquals(100, r.first); assertEquals(7000, r.last)
        val r2 = CapSearch.range(40, 0, 100) { it in 0..0 || it == 40 }
        assertEquals(0..40, r2.first..r2.last.coerceAtMost(40))
        val r3 = CapSearch.range(500, 0, 1000) { true }
        assertEquals(0..1000, r3)
        val r4 = CapSearch.range(-1000, -9000, 0) { it in -4000..-100 }
        assertEquals(-4000, r4.first); assertEquals(-100, r4.last)
    }

    @Test fun capSearchSeedAndUnsupported() {
        assertEquals(0, CapSearch.seed(listOf(20, 0, 100)) { it == 0 })
        assertNull(CapSearch.seed(listOf(20, 0, 100)) { false })
    }

    @Test fun capsRoundTripThroughJson() {
        val c = DeviceCaps.DEFAULT.copy(fingerprint = "fp", probed = true, reverb = DeviceCaps.DEFAULT.reverb + (7 to ParamCap(false, 0, 0)) + (5 to ParamCap(true, 0, 300)) + (2 to ParamCap(true, 100, 7000)), loudMaxMb = 1500, dpMaxDb = 12f)
        val back = DeviceCaps.fromJson(org.json.JSONObject(c.toJson().toString()))!!
        assertEquals(PreDelayMode.REFLECTIONS_DELAY, back.preDelayMode); assertEquals(7000, back.decayMax); assertEquals(1500, back.loudMaxMb); assertEquals(12f, back.dpMaxDb, 0f)
        assertFalse(back.supported(7)); assertTrue(back.probed)
    }

    @Test fun otherEffectsAreClampedToTheirProbedLimits() {
        val caps = DeviceCaps.DEFAULT.copy(virtMax = 800, loudMaxMb = 500, dpMaxDb = 6f, dpMinDb = -6f)
        val plan = EffectPlan.build(Profile(SpaceConfig(virtStrength = 1f, amount = 100), ToneConfig(loudness = 100, bass = 100)), caps)
        assertEquals(800, plan.virt!!.strength); assertEquals(500, plan.loudnessMb)
        assertTrue(plan.eqGains.all { it in -6f..6f })
    }

    @Test fun masterSwitchesDisableChildrenWithoutChangingThem() {
        val p = Profile()
        val spaceOff = p.with(Toggle.SPACE, false)
        assertTrue(spaceOff.switches.reverb && spaceOff.switches.virtualizer)   // children untouched
        val plan = EffectPlan.build(spaceOff)
        assertNull(plan.reverb); assertNull(plan.virt); assertNotNull(plan.loudnessMb)
        assertEquals(EffectPlan.build(p).reverb, EffectPlan.build(spaceOff.with(Toggle.SPACE, true)).reverb)   // restored
        val toneOff = EffectPlan.build(p.with(Toggle.TONE, false))
        assertNull(toneOff.loudnessMb); assertFalse(toneOff.dpOn); assertFalse(toneOff.limiter); assertNotNull(toneOff.reverb)
    }

    @Test fun offEffectsAreDisabledNotFlattened() {
        val p = Profile()
        assertNull(EffectPlan.build(p.with(Toggle.REVERB, false)).reverb)
        assertNull(EffectPlan.build(p.with(Toggle.VIRTUALIZER, false)).virt)
        assertNull(EffectPlan.build(p.with(Toggle.LOUDNESS, false)).loudnessMb)
        val noEqBass = EffectPlan.build(p.with(Toggle.EQ, false).with(Toggle.BASS, false))
        assertTrue(noEqBass.dpOn); assertFalse(noEqBass.eqStageOn)     // limiter still on, EQ stage disabled
        val none = EffectPlan.build(p.with(Toggle.EQ, false).with(Toggle.BASS, false).with(Toggle.LIMITER, false))
        assertFalse(none.dpOn)                                          // whole DP effect off
        val eqOnly = EffectPlan.build(p.with(Toggle.BASS, false).with(Toggle.LIMITER, false))
        assertTrue(eqOnly.dpOn && eqOnly.eqStageOn)
    }

    @Test fun effectiveStateFollowsMasters() {
        val p = Profile().with(Toggle.TONE, false)
        assertTrue(p.isOn(Toggle.EQ)); assertFalse(p.isEffective(Toggle.EQ)); assertFalse(p.isEffective(Toggle.LIMITER))
        assertTrue(p.isEffective(Toggle.REVERB))
    }

    @Test fun switchesSurviveJsonPerProfile() {
        val p = Profile().with(Toggle.REVERB, false).with(Toggle.TONE, false).with(Toggle.LIMITER, false)
        val back = ProfileJson.fromJson(org.json.JSONObject(ProfileJson.toJson(p).toString()))
        assertFalse(back.switches.reverb); assertFalse(back.switches.tone); assertFalse(back.tone.limiter); assertTrue(back.switches.eq)
        assertTrue(ProfileJson.fromJson(org.json.JSONObject("{}")).switches.space)
    }

    @Test fun rejectedWritesGetTheirOwnLogLine() {
        ReassertLog.clear()
        Diag.record(WriteRecord(1, 0, 7, "p", "Reverb", "decayTime", "9000", "-4", "n/a", false))
        assertTrue(ReassertLog.entries.value.any { it.kind == "rejected" && it.reason.contains("decayTime = 9000 -> code -4") })
        ReassertLog.clear()
        Diag.record(WriteRecord(2, 0, 7, "p", "Reverb", "decayTime", "3000", "0", "3000", false))
        assertTrue(ReassertLog.entries.value.none { it.kind == "rejected" })
    }

    @Test fun builtInDefaultsMatchThePhone() {
        val c = DeviceCaps.DEFAULT
        assertEquals(PreDelayMode.REVERB_DELAY, c.preDelayMode); assertEquals(65, c.max(7)); assertEquals(7000, c.decayMax)
        assertFalse(c.supported(4)); assertFalse(c.supported(5)); assertEquals(0, c.max(6)); assertEquals(-6000, c.min(6))
        assertEquals(-60f, c.dpMinDb, 0f); assertEquals(30f, c.dpMaxDb, 0f)
        val w = ReverbWire.writes(ReverbMath.toParams(RoomPreset.HALL.controls, 1f)).map { it.first }
        assertFalse(4 in w); assertFalse(5 in w)
    }

    @Test fun wetSpansTheWholeRangeAndNeverBoosts() {
        assertEquals(0, ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = 1f), 1f).reverbMb)
        assertTrue(ReverbMath.toParams(RoomPreset.HALL.controls.copy(wet = .5f), 1f).reverbMb in -3500..-2500)
    }

    @Test fun virtualizerModeFollowsTheRouteByDefault() {
        VirtSupport.load(null)
        assertTrue(VirtMath.toParams(VirtMode.AUTO, 1f, 1f, cls = DeviceClass.HEADPHONES, routeKey = "Bluetooth")!!.binaural)
        val sp = VirtMath.toParams(VirtMode.AUTO, 1f, 1f, cls = DeviceClass.SPEAKER, routeKey = "speaker")!!
        assertFalse(sp.binaural); assertFalse(sp.auto)
        assertTrue(EffectPlan.build(Profile(), DeviceCaps.DEFAULT, DeviceClass.HEADPHONES, "Bluetooth").virt!!.binaural)
    }

    @Test fun refusedModeFallsBackToAutoAndIsCachedPerOutput() {
        VirtSupport.load(null)
        assertTrue(VirtSupport.refuse("TRANSAURAL", "Bluetooth")); assertFalse(VirtSupport.refuse("TRANSAURAL", "Bluetooth"))
        val bt = VirtMath.toParams(VirtMode.SPEAKER, 1f, 1f, routeKey = "Bluetooth")!!
        assertTrue(bt.auto)
        assertFalse(VirtMath.toParams(VirtMode.SPEAKER, 1f, 1f, routeKey = "speaker")!!.auto)
        VirtSupport.load("TRANSAURAL@speaker"); assertTrue(VirtSupport.refused("TRANSAURAL", "speaker")); assertFalse(VirtSupport.refused("TRANSAURAL", "Bluetooth"))
        VirtSupport.load(null)
    }

    @Test fun presetsKeepTheUsersModeChoice() {
        val c = SpaceConfig(virtMode = VirtMode.OFF).withPreset(SPACE_PRESETS[0])
        assertEquals(VirtMode.OFF, c.virtMode)
    }

    @Test fun profilesWithoutAModeKeyDefaultToAuto() {
        val back = ProfileJson.fromJson(org.json.JSONObject("{\"space\":{\"virtMode\":\"SPEAKER\"}}"))
        assertEquals(VirtMode.AUTO, back.space.virtMode)
    }
}
