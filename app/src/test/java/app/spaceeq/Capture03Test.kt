package app.spaceeq

import app.spaceeq.capture.BlockMath
import app.spaceeq.capture.CapturePlan
import app.spaceeq.capture.MeterMath
import app.spaceeq.core.AppChoice
import app.spaceeq.core.AppPolicy
import app.spaceeq.core.CaptureFx
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.EngineKind
import app.spaceeq.core.EqMath
import app.spaceeq.core.EqShape
import app.spaceeq.core.Grid
import app.spaceeq.core.Profile
import app.spaceeq.core.ProfileJson
import app.spaceeq.core.Switches
import app.spaceeq.core.ToneConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class Capture03Test {
    private val spotify = "com.spotify.music"
    private val flat = ToneConfig(shape = EqShape.FLAT, gains = EqMath.shapeGains(EqShape.FLAT, 0), bass = 0, loudness = 0, limiter = false)
    private val quiet = Switches(reverb = false, virtualizer = false)
    private fun plan(p: Profile) = CapturePlan.build(p, EffectPlan.build(p))

    @Test fun autoSendsMusicToCaptureAndTheRestToSystem() {
        assertEquals(EngineKind.CAPTURE, AppPolicy.engineFor(spotify, emptyMap(), "USAGE_MEDIA"))
        assertEquals(EngineKind.CAPTURE, AppPolicy.engineFor("com.maxmpz.audioplayer", emptyMap()))
        assertEquals(EngineKind.SYSTEM, AppPolicy.engineFor("com.google.android.youtube", emptyMap(), "USAGE_MEDIA"))
        assertEquals(EngineKind.OFF, AppPolicy.engineFor("com.whatsapp", emptyMap(), "USAGE_MEDIA"))
    }

    @Test fun explicitChoicesWin() {
        val c = mapOf(spotify to AppChoice.SYSTEM, "a.b" to AppChoice.CAPTURE, "c.d" to AppChoice.OFF)
        assertEquals(EngineKind.SYSTEM, AppPolicy.engineFor(spotify, c))
        assertEquals(EngineKind.CAPTURE, AppPolicy.engineFor("a.b", c))
        assertEquals(EngineKind.OFF, AppPolicy.engineFor("c.d", c))
    }

    @Test fun oldSwitchesMigrate() {
        val m = AppPolicy.overridesFromJson("""{"com.whatsapp":true,"$spotify":false,"x.y":true}""")
        assertEquals(AppChoice.AUTO_ALLOWED, m["com.whatsapp"])
        assertEquals(AppChoice.OFF, m[spotify])
        // switched on stays on even where the default is off, and music among them is captured
        assertEquals(EngineKind.SYSTEM, AppPolicy.engineFor("com.whatsapp", m, "USAGE_VOICE_COMMUNICATION"))
        assertEquals(EngineKind.CAPTURE, AppPolicy.engineFor(spotify, mapOf(spotify to AppChoice.AUTO_ALLOWED)))
        assertEquals(m, AppPolicy.overridesFromJson(AppPolicy.overridesToJson(m)))
    }

    @Test fun planWithEverythingOffIsUnity() {
        val c = plan(Profile(tone = flat, switches = quiet))
        assertNull(c.graphicEq); assertNull(c.session); assertNull(c.crossfeedMode); assertNull(c.widen); assertNull(c.convolverFile)
        assertEquals(0f, c.gainLeftDb, 0f); assertEquals(0f, c.gainRightDb, 0f); assertEquals(0f, c.postGainDb, 0f)
        assertEquals(CapturePlan.OPEN_THRESHOLD_DB, c.limiterThresholdDb, 0f); assertFalse(c.truePeak)
    }

    @Test fun planMapsEqGainsLoudnessLimiterAndBalance() {
        val p = Profile(tone = flat.copy(shape = EqShape.V, gains = EqMath.shapeGains(EqShape.V, 100), bass = 50, warmth = 40, loudness = 40, limiter = true, balance = 50), switches = quiet)
        val e = EffectPlan.build(p); val c = CapturePlan.build(p, e)
        val nodes = c.graphicEq!!.removePrefix("GraphicEQ: ").split(";").filter { it.isNotBlank() }.map { n -> n.trim().split(" ").map { it.toFloat() } }
        assertEquals(Grid.N, nodes.size)
        for (i in 0 until Grid.N) assertEquals(e.eqGains[i] + e.postGains[i], nodes[i][1], .006f)
        assertEquals(4f, c.postGainDb, .01f)
        assertTrue(c.truePeak); assertEquals(e.limiterCfg.thresholdDb, c.limiterThresholdDb, 0f)
        assertEquals(e.inputGainsDb[0], c.gainLeftDb, 0f); assertTrue(c.gainLeftDb < c.gainRightDb)
    }

    @Test fun captureEffectsNeedTheirSwitchAndTrimLowersBothChannels() {
        val fx = CaptureFx(crossfeedMode = 3, widen = 70, convolverFile = "builtin:Church.flac", trimDb = -2.5f, trimOn = true)
        val off = plan(Profile(tone = flat, switches = quiet, capture = fx))
        assertNull(off.crossfeedMode); assertNull(off.widen); assertNull(off.convolverFile)
        val on = plan(Profile(tone = flat, switches = quiet.copy(crossfeed = true, widen = true, convolver = true), capture = fx))
        assertEquals(3, on.crossfeedMode); assertEquals(70, on.widen); assertEquals("builtin:Church.flac", on.convolverFile)
        assertEquals(-2.5f, on.gainLeftDb, 0f); assertEquals(-2.5f, on.gainRightDb, 0f)
    }

    @Test fun reverbAndDynamicsGoToTheOutputSessionWithAGuardLimiter() {
        val s = plan(Profile(tone = flat.copy(night = true), switches = Switches())).session
        assertNotNull(s)
        assertTrue(s!!.limiter); assertNotNull(s.reverb); assertTrue(s.mbc.on)
        assertFalse(s.eqStageOn); assertFalse(s.postStageOn); assertNull(s.loudnessMb)
        assertTrue(s.inputGainsDb.all { it == 0f })
    }

    @Test fun oldProfilesLoadWithCaptureEffectsOff() {
        val old = ProfileJson.toJson(Profile()).apply { remove("capture"); getJSONObject("switches").apply { remove("crossfeed"); remove("widen"); remove("convolver") } }
        val p = ProfileJson.fromJson(JSONObject(old.toString()))
        assertEquals(CaptureFx(), p.capture)
        assertFalse(p.switches.crossfeed || p.switches.widen || p.switches.convolver)
        val q = Profile(switches = Switches(crossfeed = true, convolver = true), capture = CaptureFx(5, 30, "user:a.wav", -3f))
        val back = ProfileJson.fromJson(ProfileJson.toJson(q))
        assertEquals(q.capture, back.capture); assertEquals(q.switches, back.switches)
    }

    @Test fun peaksSeeEveryFrame() {
        val buf = FloatArray(2048); buf[2 * 1021] = -.9f; buf[2 * 3 + 1] = .4f
        val out = FloatArray(2); BlockMath.peaks(buf, 1024, out)
        assertEquals(.9f, out[0], 0f); assertEquals(.4f, out[1], 0f)
    }

    @Test fun hardLeftLightsOnlyLeft() {
        val m = MeterMath(); val none = floatArrayOf(0f, 0f)
        var s = m.update(1000, none, floatArrayOf(1.2f, 0f), none, 0f, 0)
        assertEquals(listOf(true, false), s.clip)
        assertEquals(1.58f, s.excessDb, .02f)
        // held for 1.5 s, then released
        s = m.update(2400, none, floatArrayOf(.1f, .1f), none, 0f, 0)
        assertTrue(s.clip[0]); assertEquals(1.58f, s.hold[0], .02f); assertEquals(-20f, s.hold[1], .01f)
        s = m.update(2600, none, floatArrayOf(.1f, .1f), none, 0f, 0)
        assertFalse(s.clip[0]); assertEquals(-20f, s.hold[0], .01f)
        m.reset(); assertEquals(0f, m.update(2700, none, none, none, 0f, 0).excessDb, 0f)
    }

    @Test fun compareGainMatchesLoudnessWithoutGoingOverFullScale() {
        assertEquals(2f, BlockMath.compareGain(.04f, .01f, .25f), 1e-4f)
        assertEquals(.5f, BlockMath.compareGain(.01f, .04f, .9f), 1e-4f)
        assertEquals(1.25f, BlockMath.compareGain(1f, .01f, .8f), 1e-4f)
        assertEquals(1f, BlockMath.compareGain(0f, 0f, 0f), 0f)
    }

    @Test fun gainRampsAndCrossfadeReachesItsTarget() {
        val src = FloatArray(2048) { sin(it * .01f) }; val dst = FloatArray(2048)
        BlockMath.gain(src, dst, 1024, 1f, 1f, .5f, .5f)
        assertTrue(abs(dst[0] - src[0]) < 1e-3f); assertEquals(src[2047] * .5f, dst[2047], 1e-5f)
        val a = FloatArray(2048) { 1f }; val b = FloatArray(2048)
        val mix = BlockMath.crossfade(a, b, 1024, 0f, 1f, 576)
        assertEquals(1f, mix, 0f); assertTrue(a[0] > .99f); assertEquals(0f, a[2047], 0f)
    }
}
