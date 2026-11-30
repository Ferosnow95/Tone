package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

class Dsp02Test {
    private val SAMPLE = """
        Preamp: -6.2 dB
        Filter 1: ON LSC Fc 105 Hz Gain 6.4 dB Q 0.70
        Filter 2: ON PK Fc 2870 Hz Gain -3.1 dB Q 1.85
        Filter 3: ON PK Fc 5600 Hz Gain 2.0 dB Q 3.20
        Filter 4: OFF PK Fc 8000 Hz Gain 5.0 dB Q 2.00
        Filter 5: ON HSC Fc 10000 Hz Gain -2.5 dB Q 0.70
    """.trimIndent()

    // ---- AutoEQ parser

    @Test fun parsesPreampAndFilters() {
        val (pre, fl) = AutoEqParser.parse(SAMPLE)!!
        assertEquals(-6.2f, pre, 0f)
        assertEquals(5, fl.size)
        assertEquals(FilterType.LSC, fl[0].type); assertEquals(105f, fl[0].fc, 0f); assertEquals(6.4f, fl[0].gainDb, 0f); assertEquals(0.7f, fl[0].q, 0f)
        assertEquals(FilterType.PK, fl[1].type); assertEquals(1.85f, fl[1].q, 0f)
        assertFalse(fl[3].enabled)
        assertEquals(FilterType.HSC, fl[4].type)
    }

    @Test fun rejectsTextWithoutFilters() { assertNull(AutoEqParser.parse("Preamp: -3 dB\nnothing here")) }

    @Test fun parsesIndexLines() {
        val md = """
            # Index
            - [Sennheiser HD 600](./oratory1990/over-ear/Sennheiser%20HD%20600) by oratory1990
            - [1MORE Aero (ANC Off)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20Off)) by HypetheSonics on GRAS RA0045
        """.trimIndent()
        val l = AutoEqParser.parseIndex(md)
        assertEquals(2, l.size)
        assertEquals("Sennheiser HD 600", l[0].name); assertEquals("oratory1990", l[0].source); assertEquals("over-ear", l[0].form)
        assertEquals("1MORE Aero (ANC Off)", l[1].name); assertEquals("GRAS RA0045", l[1].detail)
        assertEquals("https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/oratory1990/over-ear/Sennheiser%20HD%20600/Sennheiser%20HD%20600%20ParametricEQ.txt", AutoEqParser.profileUrl(l[0]))
        assertTrue(AutoEqParser.profileUrl(l[1]).endsWith("/1MORE%20Aero%20(ANC%20Off)%20ParametricEQ.txt"))
        assertEquals(listOf(l[0]), AutoEqParser.search(l, "hd 600"))
        assertEquals(listOf(l[1]), AutoEqParser.search(l, "gras aero"))
    }

    @Test fun percentCodingRoundTrips() {
        val s = "Beats Solo3+ (ANC) é"
        assertEquals(s, Pct.decode(Pct.encode(s)))
    }

    @Test fun filtersMapOntoTheGrid() {
        val (_, fl) = AutoEqParser.parse(SAMPLE)!!
        val g = Biquad.toGrid(fl)
        assertEquals(Grid.N, g.size)
        // the 105 Hz low shelf lifts the bass by about its gain, the disabled filter does nothing at 8 kHz
        assertTrue("bass ${g[0]}", g[0] in 5.0f..7.0f)
        assertTrue(g[Grid.CENTERS.toList().indexOf(2500f)] < -1f)
        // a single peak is centred where it should be
        val pk = Biquad.toGrid(listOf(ParamFilter(FilterType.PK, 1000f, 6f, 1f)))
        assertEquals(Grid.CENTERS.toList().indexOf(1000f), pk.indices.maxByOrNull { pk[it] })
        assertEquals(6f, pk[Grid.CENTERS.toList().indexOf(1000f)], 0.8f)
        assertEquals(0f, pk[0], 0.2f)
    }

    // ---- layer summing

    private fun profile(t: ToneConfig = ToneConfig(), sw: Switches = Switches()) = Profile(tone = t, switches = sw)

    @Test fun layersSumInDb() {
        val (pre, fl) = AutoEqParser.parse(SAMPLE)!!
        val auto = AutoEqProfile("X", "src", "p", pre, fl)
        val flat = ToneConfig(shape = EqShape.FLAT, base = EqShape.FLAT, gains = List(10) { 0f }, bass = 0, loudness = 0)
        val only = EqLayers.compute(profile(flat), auto)
        assertArrayEquals(Biquad.toGrid(fl), only.autoEq, 1e-4f)
        assertArrayEquals(only.autoEq, only.sum, 1e-4f)
        // adding a user bump adds exactly that curve on top
        val gains = List(10) { if (it == 5) 3f else 0f }
        val both = EqLayers.compute(profile(flat.copy(gains = gains)), auto)
        val user = Layers.userCurve(gains)
        for (i in 0 until Grid.N) assertEquals(only.autoEq[i] + user[i], both.sum[i], 1e-3f)
        assertEquals(-6.2f, both.preampDb, 1e-4f)   // limiter on: the profile preamp only
    }

    @Test fun layerTogglesRemoveTheirLayer() {
        val (pre, fl) = AutoEqParser.parse(SAMPLE)!!
        val auto = AutoEqProfile("X", "src", "p", pre, fl)
        val flat = ToneConfig(gains = List(10) { 0f }, bass = 0)
        val off = EqLayers.compute(profile(flat, Switches(autoeq = false)), auto)
        assertTrue(off.autoEq.all { it == 0f }); assertEquals(0f, off.preampDb, 0f)
        val toneOff = EqLayers.compute(profile(flat.copy(bassTilt = 3f), Switches(tone = false)), auto)
        assertTrue(toneOff.sum.all { it == 0f })
    }

    @Test fun planUsesTheSumAndKeepsBalanceOutOfTheCurve() {
        val (pre, fl) = AutoEqParser.parse(SAMPLE)!!
        val auto = AutoEqProfile("X", "src", "p", pre, fl)
        val p = profile(ToneConfig(balance = -50))
        val plan = EffectPlan.build(p, DeviceCaps.DEFAULT, DeviceClass.HEADPHONES, "Bluetooth", auto)
        assertTrue(plan.eqStageOn && plan.dpOn)
        assertEquals(plan.preampDb, plan.inputGainsDb[0], 1e-4f)          // left is the near side
        assertTrue(plan.inputGainsDb[1] < plan.preampDb - 5f)            // right is cut
        // speakers never get a headphone profile
        val sp = EffectPlan.build(p, DeviceCaps.DEFAULT, DeviceClass.SPEAKER, "speaker", auto)
        assertEquals(0f, sp.breakdown!!.autoEq.max(), 0f)
    }

    @Test fun targetsAreRelativeToHarmanWithAutoEq() {
        val h = Layers.target(TargetCurve.HARMAN, false); val withAuto = Layers.target(TargetCurve.HARMAN, true)
        assertTrue(h[0] > 3f); assertTrue(withAuto.all { abs(it) < 1e-4f })
        val hb = Layers.target(TargetCurve.HARMAN_BASS, true)
        assertTrue(hb[0] > 2f)
        val n = Layers.target(TargetCurve.NEUTRAL, true)
        assertTrue(n[0] < -3f)                                            // neutral removes Harman's bass shelf
        assertTrue(Layers.target(TargetCurve.OFF, true).all { it == 0f })
    }

    @Test fun tiltsAndBassTunerMoveTheRightEnd() {
        val t = Layers.tilt(4f, 0f); assertTrue(t[0] > 3.5f && t[Grid.N - 1] < 0.1f)
        val u = Layers.tilt(0f, -4f); assertTrue(u[Grid.N - 1] < -3f && abs(u[0]) < 0.1f)
        val low = Layers.bassShelf(6f, 60); val high = Layers.bassShelf(6f, 200)
        val i = Grid.CENTERS.toList().indexOf(125f)
        assertTrue(high[i] > low[i])                                      // a higher corner reaches further up
        assertEquals(3f, Layers.bassShelf(6f, 100)[Grid.CENTERS.toList().indexOf(100f)], 1e-3f)
    }

    @Test fun noLimiterCutsLeftoverBoost() {
        val boosted = profile(ToneConfig(bass = 100, limiter = false))
        val b = EqLayers.compute(boosted, null)
        assertTrue(b.preampDb < 0f)
        assertEquals(0f, EqLayers.compute(boosted.copy(tone = boosted.tone.copy(limiter = true)), null).preampDb, 0f)
    }

    @Test fun balanceGains() {
        assertArrayEquals(floatArrayOf(0f, 0f), Balance.gains(0), 0f)
        val l = Balance.gains(-100); assertEquals(0f, l[0], 0f); assertEquals(Balance.FLOOR_DB, l[1], 0f)
        val h = Balance.gains(50); assertEquals(-6.02f, h[0], 0.05f); assertEquals(0f, h[1], 0f)
    }

    // ---- compressor / dynamic bass

    @Test fun dynamicBassBoostsQuietAndBacksOffWhenLoud() {
        val b = MbcMath.dynBass(8f)
        fun gain(inDb: Float) = MbcMath.staticGainDb(inDb, b.preGainDb, b.thresholdDb, b.ratio, b.postGainDb)
        assertEquals(8f, gain(-50f), 1e-3f)
        assertEquals(0f, gain(-6f), 1e-3f)
        assertTrue(gain(-30f) > gain(-12f))
        assertTrue(gain(-12f) in 0f..8f)
    }

    @Test fun nightModeCompressesAndMakesUp() {
        val p = MbcMath.build(0f, 0f, true, 0f)
        assertTrue(p.on && p.bands.all { it.enabled && it.ratio >= 4f && it.postGainDb > 6f && it.thresholdDb <= -30f })
        // a quiet passage rises, a loud one ends up well below where it started relative to the quiet one
        val b = p.bands[1]
        val quiet = MbcMath.staticGainDb(-50f, 0f, b.thresholdDb, b.ratio, b.postGainDb)
        val loud = MbcMath.staticGainDb(-6f, 0f, b.thresholdDb, b.ratio, b.postGainDb)
        assertTrue(quiet > 0f && loud < quiet - 10f)
        val plan = EffectPlan.build(profile(ToneConfig(night = true, limiter = false)))
        assertTrue(plan.limiter); assertEquals(LimiterCfg.NIGHT, plan.limiterCfg); assertTrue(plan.mbc.on)
    }

    @Test fun mbcStaysOffUnlessAsked() {
        assertFalse(MbcMath.build(0f, 0f, false, 0f).on)
        assertFalse(EffectPlan.build(Profile()).mbc.on)
        val w = MbcMath.build(0f, 0f, false, 0.6f)
        assertTrue(w.on && !w.bands[0].enabled && w.bands[1].enabled && w.bands[2].enabled && !w.bands[3].enabled)
        assertTrue(EffectPlan.build(profile(ToneConfig(warmth = 60))).postStageOn)
        assertFalse(EffectPlan.build(profile(ToneConfig(warmth = 60), Switches(warmth = false))).postStageOn)
    }

    // ---- DDC

    /** Feedback-form (b0 b1 b2 a1 a2, denominator 1 - a1 z^-1 - a2 z^-2) coefficients of a peaking filter, as a .vdc line. */
    private fun vdcLine(sr: Int, vararg f: ParamFilter): String =
        "SR_$sr:" + f.joinToString(",") { x -> Biquad.coeffs(x.type, x.fc, x.gainDb, x.q, sr.toDouble()).let { k -> listOf(k[0], k[1], k[2], -k[3], -k[4]).joinToString(",") } }

    @Test fun ddcFeedbackFormMatchesTheFilterResponse() {
        val pk = ParamFilter(FilterType.PK, 100f, 5f, 0.8f); val hs = ParamFilter(FilterType.HSC, 8000f, -4f, 0.7f)
        val d = DdcParser.parse("t.vdc", vdcLine(44100, pk) + "\n" + vdcLine(48000, pk, hs))!!
        assertEquals(48000, d.sampleRate); assertEquals(2, d.sections)
        val expect = Biquad.toGrid(listOf(pk, hs))
        for (i in 0 until Grid.N) assertEquals(expect[i], d.gains[i], 0.15f)
        assertEquals(-max(0f, d.gains.max()), d.preampDb, 0f)
    }

    @Test fun ddcStandardFormIsRecognisedToo() {
        val pk = ParamFilter(FilterType.PK, 60f, 6f, 1f)
        val k = Biquad.coeffs(pk.type, pk.fc, pk.gainDb, pk.q, 44100.0)
        val d = DdcParser.parse("std", "SR_44100:" + k.joinToString(","))!!      // a1 a2 as in 1 + a1 z^-1 + a2 z^-2
        assertEquals(44100, d.sampleRate)
        assertEquals(Biquad.toGrid(listOf(pk))[Grid.CENTERS.toList().indexOf(63f)], d.gains[Grid.CENTERS.toList().indexOf(63f)], 1.0f)
    }

    @Test fun ddcRejectsGarbage() {
        assertNull(DdcParser.parse("x", "hello"))
        assertNull(DdcParser.parse("x", "SR_44100:1,2"))
        assertNull(DdcParser.parse("x", "SR_44100:1,0,0,9,9"))              // unstable either way
    }

    @Test fun ddcSurvivesJsonAndFeedsTheCurve() {
        val d = DdcParser.parse("t", vdcLine(48000, ParamFilter(FilterType.PK, 200f, 4f, 1f)))!!
        val p = profile(ToneConfig(ddc = d, gains = List(10) { 0f }, bass = 0))
        val back = ProfileJson.fromJson(ProfileJson.toJson(p))
        assertEquals(d.gains, back.tone.ddc!!.gains)
        val b = EqLayers.compute(back, null)
        assertTrue(b.ddc.max() > 3f); assertEquals(b.ddc.max(), b.sum.max(), 1e-3f)
        assertTrue(b.preampDb < -3f)
        assertTrue(EqLayers.compute(back.with(Toggle.DDC, false), null).ddc.all { it == 0f })
    }

    // ---- persistence

    @Test fun newSettingsRoundTrip() {
        val p = Profile(
            tone = ToneConfig(bassFreq = 90, target = TargetCurve.HARMAN_BASS, bassTilt = -2.5f, trebleTilt = 1.5f, balance = 30, warmth = 40, dynBass = 55, dynamics = 35, night = true),
            switches = Switches(autoeq = false, comp = false, dynBass = false, warmth = false, ddc = false), style = "club",
        )
        val b = ProfileJson.fromJson(ProfileJson.toJson(p))
        assertEquals(p.tone, b.tone); assertEquals(p.switches, b.switches); assertEquals("club", b.style)
        // a 0.1.x profile (none of the new keys) loads with the defaults
        val old = org.json.JSONObject(ProfileJson.toJson(Profile()).toString()).also { o -> listOf("bassFreq", "target", "balance", "ddc", "style", "night").forEach { o.remove(it) } }
        assertEquals(ToneConfig().target, ProfileJson.fromJson(old).tone.target)
    }

    @Test fun autoEqStoreRoundTripAndLookup() {
        val (pre, fl) = AutoEqParser.parse(SAMPLE)!!
        val a = AutoEqAssign("Bluetooth:AA:BB", "WH-1000XM5", AutoEqProfile("Sony WH-1000XM5", "oratory1990", "x/y/z", pre, fl, edited = true))
        val m = AutoEqStore.fromJson(AutoEqStore.toJson(mapOf(a.key to a)))
        assertEquals(a, m[a.key])
        assertEquals(a, AutoEqStore.lookup(m, RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", "WH-1000XM5", "AA:BB")))
        assertEquals(a, AutoEqStore.lookup(m, RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", "wh-1000xm5", "CC:DD")))   // same name, new address
        assertNull(AutoEqStore.lookup(m, RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", "Other", "EE")))
        assertNull(AutoEqStore.lookup(m, RouteInfo(DeviceClass.SPEAKER, "speaker", "WH-1000XM5")))
    }

    @Test fun stylesApplyAndChangeSpace() {
        for (st in EFFECT_STYLES) {
            val p = st.apply(Profile())
            assertTrue(st.id, p.switches.space && p.space.amount > 0)
        }
        val club = EFFECT_STYLES.first { it.id == "club" }.apply(Profile())
        assertEquals(80, club.tone.bassFreq); assertTrue(club.tone.dynBass > 0)
    }

    // ---- real .vdc files (jadilson12/Viper4Android-presets and programminghoch10/ViPER4AndroidRepackaged)

    private fun res(n: String) = javaClass.classLoader!!.getResource("ddc/$n")!!.readText()

    @Test fun realFilesUseTheFeedbackSignConvention() {
        for (n in listOf("soundmagic_e10.vdc", "lg_hbs800.vdc", "icesound_test.vdc")) {
            val sections = Regex("SR_48000:(.*)").find(res(n))!!.groupValues[1].split(',').map { it.trim().toDouble() }.chunked(5)
            // read as 1 + a1 z^-1 + a2 z^-2 these would be unstable; read as 1 - a1 z^-1 - a2 z^-2 every one is stable (or on the unit circle)
            assertTrue(n, sections.any { !Biquad.stable(it[3], it[4]) })
            assertTrue(n, sections.all { abs(it[4]) <= 1.0 + 1e-9 && abs(it[3]) <= 1.0 - it[4] + 1e-9 })
            val d = DdcParser.parse(n, res(n))!!
            assertEquals(48000, d.sampleRate); assertEquals(sections.size, d.sections)
            assertEquals(Grid.N, d.gains.size); assertTrue(n, d.gains.all { abs(it) < 30f })
        }
    }

    @Test fun realFileResponseIsAHeadphoneCorrection() {
        // Soundmagic E10 (3 sections): the first peaking section is a +1.5 dB-ish bass lift at about 100 to 200 Hz, so the correction is audible but modest
        val d = DdcParser.parse("E10", res("soundmagic_e10.vdc"))!!
        assertEquals(3, d.sections)
        assertTrue("peak ${d.gains.max()}", d.gains.max() in 0.5f..12f)
        val k = Regex("SR_48000:(.*)").find(res("soundmagic_e10.vdc"))!!.groupValues[1].split(',').map { it.trim().toDouble() }.chunked(5)
            .map { doubleArrayOf(it[0], it[1], it[2], -it[3], -it[4]) }
        val i = Grid.CENTERS.toList().indexOf(1000f)
        assertEquals(k.sumOf { Biquad.magDb(it, 1000f, 48000.0).toDouble() }.toFloat(), d.gains[i], 0.4f)
    }

    @Test fun realFilesWithAUnitCirclePoleStillLoad() {
        val d = DdcParser.parse("ice", res("icesound_test.vdc"))
        assertNotNull(d); assertEquals(12, d!!.sections)
    }

    @Test fun emptyRealFileIsRejected() { assertNull(DdcParser.parse("empty", res("empty.vdc"))) }

    @Test fun ddcIndexAndTreeParsing() {
        val l = DdcIndex.parse("j|DDC/Sony MDR-7506.vdc\np|ViperVDC/LG HBS-800.vdc\nbad line\nj|DDC/readme.txt")
        assertEquals(2, l.size); assertEquals("Sony MDR-7506", l[0].name); assertEquals("jadilson12/Viper4Android-presets", l[0].repo)
        assertEquals("https://raw.githubusercontent.com/programminghoch10/ViPER4AndroidRepackaged/HEAD/ViperVDC/LG%20HBS-800.vdc", DdcIndex.url(l[1]))
        assertEquals(listOf(l[1]), DdcIndex.search(l, "hbs"))
        val json = """{"tree":[{"path":"DDC","type":"tree"},{"path":"DDC/A B.vdc","type":"blob"},{"path":"x.txt","type":"blob"}]}"""
        assertEquals(listOf("DDC/A B.vdc"), DdcIndex.parseTree(json))
    }

    @Test fun bundledIndexParses() {
        val f = java.io.File("src/main/assets/ddc_index.txt")
        assertTrue(f.exists())
        assertTrue(DdcIndex.parse(f.readText()).size > 400)
    }

    @Test fun ddcStoreRoundTripAndLookup() {
        val d = DdcData("x", 48000, 2, List(Grid.N) { it / 10f })
        val m = DdcStore.fromJson(DdcStore.toJson(mapOf("Bluetooth:AA" to DdcAssign("Bluetooth:AA", "Buds", d))))
        assertEquals(d, m["Bluetooth:AA"]!!.data)
        assertNotNull(DdcStore.lookup(m, RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", "buds", "ZZ")))
        assertNull(DdcStore.lookup(m, RouteInfo(DeviceClass.SPEAKER, "speaker", "buds")))
        val plan = EffectPlan.build(Profile(tone = ToneConfig(bass = 0)), DeviceCaps.DEFAULT, DeviceClass.HEADPHONES, "Bluetooth", null, d)
        assertTrue(plan.breakdown!!.ddc.max() > 2f)
    }
}
