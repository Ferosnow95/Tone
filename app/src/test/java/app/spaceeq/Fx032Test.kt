package app.spaceeq

import app.spaceeq.capture.BiquadBank
import app.spaceeq.capture.CapturePlan
import app.spaceeq.capture.FxEnv
import app.spaceeq.capture.IrNorm
import app.spaceeq.capture.VolumeMath
import app.spaceeq.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class Fx032Test {
    private val assets = File("src/main/assets")

    private val bands = listOf(
        PeqBand(PeqType.PEAK, 1000f, 6f, 2f), PeqBand(PeqType.LOW_SHELF, 120f, -5f, .7f), PeqBand(PeqType.HIGH_SHELF, 6000f, 4f, .7f),
        PeqBand(PeqType.HIGH_PASS, 40f, 0f, .7f), PeqBand(PeqType.LOW_PASS, 16000f, 0f, .7f), PeqBand(PeqType.NOTCH, 3000f, 0f, 4f),
    )

    private fun full() = EffectsConfig(
        ParametricConfig(true, bands + PeqBand(PeqType.PEAK, 500f, 3f, 1f, PeqChannel.LEFT, false)),
        CompanderConfig(true, .1f, 3, 1, gains = listOf(.1f, .2f, .3f, -.4f, -.5f, 0f, 1f)),
        TubeConfig(true, 6f), VirtualBassConfig(true, 40, 70), DynLoudnessConfig(true, 75, 60), HearingConfig(true, 80),
        EarSafetyConfig(true, SafetyMode.AUTO_GUARD, false, 90, 108, false),
        LiveProgConfig(depthOn = true, values = mapOf("builtin:depthsurround.eel" to mapOf("strength" to 500f))),
        ReverbEngineConfig(5, true), ConvolverOptions(IrMode.MINIMUM_PHASE, true),
    )

    // ------------------------------------------------------------ persistence

    @Test fun profilesWithoutEffectsLoadWithEverythingOff() {
        val o = ProfileJson.toJson(Profile()).also { it.remove("fx") }
        val p = ProfileJson.fromJson(JSONObject(o.toString()))
        assertEquals(EffectsConfig(), p.fx)
        with(p.fx) { assertFalse(parametric.on || compander.on || tube.on || virtualBass.on || loudness.on || hearing.on || earSafety.on || liveProg.depthOn || liveProg.scriptsOn || reverb.useEngine) }
        assertEquals(Profile(), p)
    }

    @Test fun effectsRoundTrip() {
        val p = Profile(fx = full())
        assertEquals(p, ProfileJson.fromJson(JSONObject(ProfileJson.toJson(p).toString())))
    }

    @Test fun badValuesAreClamped() {
        val o = JSONObject("""{"peq":{"on":true,"bands":[{"type":"NOPE","f":5,"g":99,"q":0}]},"tube":{"drive":80},"vbass":{"cutoff":500},"reverb":{"preset":3}}""")
        val c = FxJson.fromJson(o)
        assertEquals(PeqBand(PeqType.PEAK, 20f, 15f, .1f), c.parametric.bands.single())
        assertEquals(12f, c.tube.driveDb, 0f); assertEquals(110, c.virtualBass.cutoffHz); assertEquals(0, c.reverb.preset)
    }

    // ------------------------------------------------------------ parametric EQ

    /** Gain in dB the bank really gives a sine, per channel. */
    private fun measure(bank: () -> BiquadBank, f: Float): Pair<Float, Float> {
        val b = bank(); val n = 48000
        val buf = FloatArray(n * 2) { (0.25 * sin(2 * PI * f * (it / 2) / 48000.0)).toFloat() }
        val block = FloatArray(1024)
        var at = 0
        while (at < buf.size) {
            val len = minOf(block.size, buf.size - at)
            buf.copyInto(block, 0, at, at + len); b.process(block, len / 2); block.copyInto(buf, at, 0, len); at += len
        }
        fun gain(ch: Int): Float {
            var s = 0.0
            for (i in n / 2 until n) s += buf[2 * i + ch].toDouble() * buf[2 * i + ch]
            return (20 * log10(sqrt(s / (n / 2)) / (0.25 / sqrt(2.0)) + 1e-9)).toFloat()
        }
        return gain(0) to gain(1)
    }

    private fun bankOf(c: ParametricConfig) = {
        BiquadBank(Parametric.active(c, true).map { Parametric.coeffs(it) }, Parametric.active(c, false).map { Parametric.coeffs(it) })
    }

    @Test fun measuredResponseMatchesTheCurve() {
        for (band in bands) {
            val c = ParametricConfig(true, listOf(band))
            for (f in listOf(31f, 60f, 120f, 500f, 1000f, 1500f, 3300f, 6000f, 12000f)) {
                val want = Parametric.responseDb(c, f, true)
                if (want < -30f) continue
                assertEquals("$band at $f", want, measure(bankOf(c), f).first, .5f)
            }
        }
        val all = ParametricConfig(true, bands)
        for (f in listOf(80f, 1000f, 9000f)) assertEquals(Parametric.responseDb(all, f, true), measure(bankOf(all), f).first, .5f)
    }

    @Test fun aLeftBandOnlyTouchesTheLeft() {
        val c = ParametricConfig(true, listOf(PeqBand(PeqType.PEAK, 1000f, 9f, 1f, PeqChannel.LEFT)))
        val (l, r) = measure(bankOf(c), 1000f)
        assertEquals(9f, l, .3f); assertEquals(0f, r, .01f)
        assertEquals(0f, Parametric.responseDb(c, 1000f, false), 0f)
    }

    @Test fun graphicBandsBecomeMatchingPeaks() {
        val g = EqMath.shapeGains(EqShape.V, 100)
        val c = ParametricConfig(true, Parametric.fromGraphic(g))
        assertEquals(10, c.bands.size)
        for (i in 0 until 10) assertEquals(g[i], Parametric.responseDb(c, EqMath.FREQS[i], true), .25f)
    }

    // ------------------------------------------------------------ plans

    private fun plan(p: Profile, env: FxEnv = FxEnv()) = CapturePlan.build(p, EffectPlan.build(p, autoEq = env.autoEq, ddc = env.ddc), env)

    private val flat = Profile(tone = ToneConfig(shape = EqShape.FLAT, gains = List(10) { 0f }, bass = 0, loudness = 0))

    @Test fun parametricRunsExactForCaptureAndSampledForSystemEffects() {
        val p = flat.copy(fx = EffectsConfig(parametric = ParametricConfig(true, listOf(PeqBand(gainDb = 8f)))))
        val system = EffectPlan.build(p)
        assertTrue(system.eqStageOn && system.dpOn)
        assertTrue(system.eqGains.max() > 4f)
        val c = plan(p)
        assertNull(c.graphicEq)
        assertEquals(1, c.fx.left.size); assertEquals(1, c.fx.right.size); assertTrue(c.fx.parametric)
        val off = plan(p.copy(switches = p.switches.copy(tone = false)))
        assertTrue(off.fx.left.isEmpty() && off.graphicEq == null)
    }

    @Test fun autoEqRunsItsOwnFiltersOnCapture() {
        val auto = AutoEqProfile("x", "y", "z", -6f, listOf(ParamFilter(FilterType.PK, 3000f, 6f, 5f), ParamFilter(FilterType.PK, 100f, 2f, 1f, false)))
        val p = flat
        val c = plan(p, FxEnv(autoEq = auto))
        assertNull(c.graphicEq)
        assertEquals(1, c.fx.left.size)
        assertEquals(-6f, c.gainLeftDb, .01f)
        // the other layers stay in the graphic EQ
        val bass = plan(p.copy(tone = p.tone.copy(bass = 60)), FxEnv(autoEq = auto))
        assertNotNull(bass.graphicEq)
        assertEquals(1, bass.fx.left.size)
    }

    @Test fun ddcUsesTheEngineWhenTheFileAllows() {
        val text = File(assets, "DDC/Butterworth.vdc").readText()
        val d = DdcParser.parse("Butterworth", text)!!
        assertEquals(text, d.text)
        val p = flat.copy(tone = flat.tone.copy(ddc = d))
        assertEquals(text, plan(p).fx.ddc)
        assertNull(plan(p).graphicEq)
        val curveOnly = plan(flat.copy(tone = flat.tone.copy(ddc = d.copy(text = ""))))
        assertNull(curveOnly.fx.ddc); assertNotNull(curveOnly.graphicEq)
        FxStatus.block(FxId.DDC, text.hashCode(), "refused")
        try { assertNull(plan(p).fx.ddc); assertNotNull(plan(p).graphicEq) } finally { FxStatus.unblock() }
        for (f in File(assets, "DDC").listFiles()!!) assertTrue(f.name, DdcParser.parse(f.name, f.readText())!!.text.isNotEmpty())
    }

    @Test fun aSavedDdcKeepsItsFileText() {
        val d = DdcParser.parse("mh750", File(assets, "DDC/mh750.vdc").readText())!!
        val m = mapOf("k" to DdcAssign("k", "Phones", d))
        assertEquals(d, DdcStore.fromJson(DdcStore.toJson(m))["k"]!!.data)
    }

    @Test fun switchesDecideWhatReachesTheEngine() {
        val env = FxEnv(scripts = mapOf(LiveProgConfig.DEPTH to File(assets, "Liveprog/depthsurround.eel").readText()), hearing = HearingResult(List(5) { 4f }, List(5) { 0f }))
        val p = flat.copy(fx = full())
        val c = plan(p, env)
        assertEquals(6f, c.fx.tube!!, 0f); assertEquals(.4f, c.fx.virtualBass!!.strength, 1e-6f); assertNotNull(c.fx.compander)
        assertEquals(.6, c.fx.loudness!!.strength, 1e-9); assertTrue(c.fx.hearing); assertTrue(c.fx.safety!!.autoGuard)
        assertEquals(5, c.fx.reverbPreset)
        assertNull("the engine reverb replaces the system one", c.session?.reverb)
        assertTrue("strength = 500.00;" in c.fx.scripts.getValue(0).text)

        val noTone = plan(p.copy(switches = p.switches.copy(tone = false, reverb = false)), env).fx
        assertNull(noTone.tube); assertNull(noTone.compander); assertNull(noTone.loudness); assertFalse(noTone.hearing)
        assertNull(noTone.reverbPreset)
        assertNotNull("safety and scripts do not hang on the masters", noTone.safety); assertEquals(1, noTone.scripts.size)

        val speaker = plan(p, env.copy(speaker = true)).fx
        assertFalse(speaker.hearing); assertFalse(speaker.safety!!.paused)
        assertNotNull(plan(p, env.copy(hearing = null)).fx.notes[FxId.HEARING])
        assertNotNull(plan(p, env.copy(scripts = emptyMap())).fx.scriptNotes[LiveProgConfig.DEPTH])

        val none = plan(flat).fx
        assertEquals(app.spaceeq.capture.FxPlan(), none)
    }

    // ------------------------------------------------------------ LiveProg

    @Test fun parametersAreReadAndWritten() {
        val text = "desc: Test\nwidth:2<0,6,0.5>Width\nmode:1<0,2,1{Off, Soft, Hard}>Mode\nplain:5<0,10>Plain\n@init\nwidth = 2;\nmode = 1;\nplain = 5.0;\nmywidth = 9;\n@sample\n"
        val s = EelParser.parse(text)
        assertEquals("Test", s.description)
        assertEquals(listOf("width", "mode", "plain"), s.params.map { it.key })
        assertEquals(listOf("Off", "Soft", "Hard"), s.params[1].options)
        assertEquals(.1f, s.params[2].step, 0f)
        val out = EelParser.apply(text, mapOf("width" to 40f, "mode" to 2f, "absent" to 1f))
        assertTrue("width = 6.00;" in out); assertTrue("mode = 2;" in out); assertTrue("mywidth = 9;" in out)
        assertEquals(text, EelParser.apply(text, emptyMap()))
    }

    @Test fun bundledScriptsAreListedAndParse() {
        val files = File(assets, "Liveprog").list()!!.sorted()
        assertEquals(files, EelCatalog.all.map { it.file }.sorted())
        for (f in EelCatalog.all) {
            val text = File(assets, "Liveprog/${f.file}").readText()
            assertTrue(f.file, "@init" in text && "@sample" in text)
            assertFalse(f.file, "All commercial rights reserved" in text)
            for (p in EelParser.parse(text).params) assertTrue("${f.file} ${p.key}", p.value in p.min..p.max)
        }
        assertEquals("strength", EelParser.parse(File(assets, "Liveprog/depthsurround.eel").readText()).params.single().key)
    }

    // ------------------------------------------------------------ hearing match

    @Test fun staircaseFindsTheThresholdOfEveryTone() {
        val s = HearingStaircase()
        // a listener who hears the left ear from -48 dB and the right from -42 dB
        var guard = 0
        while (!s.done && guard++ < 500) s.answer(s.levelDb >= if (s.rightEar) -42f else -48f)
        assertTrue(s.done)
        val r = s.result()
        assertEquals(List(5) { 0f }, r.left); assertEquals(List(5) { 6f }, r.right)
    }

    @Test fun staircaseEndsForAnyAnswers() {
        for (answer in listOf(true, false)) {
            val s = HearingStaircase(); var n = 0
            while (!s.done && n++ < 500) { assertTrue(s.levelDb in Hearing.MIN_DB..Hearing.MAX_DB); s.answer(answer) }
            assertTrue(s.done)
        }
        val s = HearingStaircase(); repeat(10) { s.skip() }
        assertTrue(s.done); assertEquals(List(5) { 0f }, s.result().left)
    }

    @Test fun tonesStayUnderTheCeilingAndStartSilent() {
        val t = HearingTone(); t.levelDb = 20f; t.rightEar = true
        val buf = FloatArray(48000 * 2); t.fill(buf, 48000)
        val ceiling = Math.pow(10.0, Hearing.MAX_DB / 20.0).toFloat()
        assertTrue(buf.all { abs(it) <= ceiling + 1e-6f })
        assertEquals(0f, buf[1], 0f)
        assertTrue((0 until 48000).all { buf[2 * it] == 0f })
    }

    @Test fun hearingMatchDiffersPerEarAndNeverGetsLouder() {
        val r = HearingResult(listOf(0f, 0f, 0f, 8f, 8f), listOf(0f, 8f, 0f, 0f, 0f))
        val (l, rr) = Hearing.filters(r, 1f)
        val bank = { BiquadBank(l, rr) }
        val (l4, r4) = measure(bank, 4000f); val (l1, r1) = measure(bank, 1000f)
        assertTrue(l4 - r4 > 4f && r1 - l1 > 4f)
        for (f in listOf(250f, 1000f, 4000f, 5600f, 8000f)) measure(bank, f).let { assertTrue("$f $it", it.first < .1f && it.second < .1f) }
        assertEquals(mapOf("a" to r), HearingStore.fromJson(HearingStore.toJson(mapOf("a" to r))))
    }

    // ------------------------------------------------------------ dose, volume, impulse responses

    @Test fun doseFollowsTheWeeklyAllowance() {
        assertEquals(1.0, DoseMath.fraction(40 * 3600.0, 80f), 1e-9)
        assertEquals(1.0, DoseMath.fraction(20 * 3600.0, 83.0103f), 1e-4)
        assertEquals(0.0, DoseMath.fraction(3600.0, 59.9f), 0.0)
        val log = DoseLog()
        repeat(3600) { log.add(100, 1.0, 89f) }
        assertEquals(20.0, log.snapshot(100).weekPercent.toDouble(), .2)
        assertEquals(60, log.snapshot(100).todayMinutes)
        assertEquals(20.0, DoseLog.fromJson(log.toJson()).snapshot(106).weekPercent.toDouble(), .2)
        assertEquals(0f, log.snapshot(107).weekPercent, 0f)
    }

    @Test fun volumeAttenuation() {
        assertEquals(0.0 to 0.0, VolumeMath.attenuation(15, 15, 0f))
        assertEquals(20.0 to 20.0, VolumeMath.attenuation(8, 15, -20f))
        assertEquals(45.0 to 60.0, VolumeMath.attenuation(1, 15, -60f))
        assertEquals(0.0 to 90.0, VolumeMath.attenuation(0, 15, -60f))
        assertEquals(20.0, VolumeMath.attenuation(5, 10, Float.NaN).first, 1e-9)
    }

    @Test fun impulseResponsesAreNormalised() {
        val ir = FloatArray(200).also { it[0] = 4f; it[1] = 1f }
        IrNorm.normalise(ir, 2, 100)
        assertEquals(1f, ir[0], 1e-4f); assertEquals(.25f, ir[1], 1e-4f)
        val silent = FloatArray(10); assertEquals(1f, IrNorm.normalise(silent, 1, 10), 0f)
    }
}
