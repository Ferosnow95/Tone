package app.spaceeq

import app.spaceeq.core.EqMath
import app.spaceeq.core.GraphMath
import app.spaceeq.core.Grid
import app.spaceeq.core.HeroShapes
import app.spaceeq.core.SpectrumBands
import app.spaceeq.core.SpectrumFft
import app.spaceeq.core.SpectrumRing
import app.spaceeq.core.SpectrumSmoother
import app.spaceeq.core.UiSettings
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class Ui031Test {
    private val rate = 48000f
    private val fft = SpectrumFft(4096)

    private fun bands(samples: FloatArray): FloatArray = FloatArray(SpectrumBands.COUNT).also { SpectrumBands.map(fft.analyze(samples), rate / fft.size, it) }
    private fun sine(hz: Float, amp: Float) = FloatArray(4096) { (amp * sin(2 * PI * hz * it / rate)).toFloat() }

    @Test fun sineLandsInItsBand() {
        for (hz in listOf(60f, 250f, 1000f, 5000f, 12000f)) {
            val out = bands(sine(hz, .1f))
            val top = out.indices.maxByOrNull { out[it] }!!
            assertTrue("$hz Hz in band $top, expected ${SpectrumBands.bandOf(hz)}", abs(top - SpectrumBands.bandOf(hz)) <= 1)
            assertTrue(out[top] > .5f)
        }
    }

    @Test fun amplitudeOfAFullScaleSineIsAboutOne() {
        // exactly on bin 100
        val m = fft.analyze(sine(100 * rate / 4096, 1f))
        assertEquals(1f, m[100], .02f)
    }

    @Test fun silenceIsSilent() = assertTrue(bands(FloatArray(4096)).all { it == 0f })

    @Test fun lowBandsInterpolateBetweenBins() {
        val mags = FloatArray(2049) { .1f }
        val out = FloatArray(SpectrumBands.COUNT)
        SpectrumBands.map(mags, rate / 4096, out)
        // bins are far wider than the lowest bands, and none of them may be left empty
        assertTrue(out.all { it > 0f })
    }

    @Test fun visualizerBytesBecomeBins() {
        val bytes = ByteArray(1024)
        bytes[2 * 21] = 64
        val mags = FloatArray(513)
        SpectrumBands.visualizerMagnitudes(bytes, mags)
        assertEquals(.5f, mags[21], 1e-6f)
        assertEquals(0f, mags[22], 0f)
    }

    @Test fun ringKeepsTheNewestSamplesAcrossWraps() {
        val ring = SpectrumRing(16)
        val out = FloatArray(4)
        ring.writeStereo(floatArrayOf(1f, 3f), 1)
        ring.latest(out)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 2f), out, 0f)
        for (i in 1..40) ring.writeStereo(floatArrayOf(i.toFloat(), i.toFloat()), 1)
        ring.latest(out)
        assertArrayEquals(floatArrayOf(37f, 38f, 39f, 40f), out, 0f)
        assertEquals(41L, ring.written)
    }

    @Test fun peakHoldFallsSlowerThanTheLevel() {
        val s = SpectrumSmoother(1)
        repeat(30) { s.step(floatArrayOf(1f), .016f, 5) }
        repeat(30) { s.step(floatArrayOf(0f), .016f, 5) }
        assertTrue(s.peak[0] > s.level[0] + .3f)
        repeat(600) { s.step(floatArrayOf(0f), .016f, 5) }
        assertFalse(s.step(floatArrayOf(0f), .016f, 5))
    }

    @Test fun settingsFromEarlierVersionsKeepTheirValuesAndGetDefaults() {
        val old = "{\"motion\":2,\"speed\":0.7,\"size\":0.8,\"reduce\":true,\"indicator\":3,\"match\":false,\"theme\":\"ocean\"}"
        val u = UiSettings.fromJson(old)
        assertEquals(2, u.motion); assertEquals("ocean", u.theme); assertFalse(u.matchApp)
        assertEquals(0, u.spectrumStyle); assertFalse(u.spectrumOver); assertEquals(5, u.spectrumSpeed); assertTrue(u.peakHold); assertEquals(0, u.hero)
        val n = u.copy(spectrumStyle = 2, spectrumOver = true, spectrumSpeed = 9, peakHold = false, hero = 4)
        assertEquals(n, UiSettings.fromJson(n.toJson()))
        val wild = UiSettings.fromJson("{\"spec\":9,\"specSpeed\":0,\"hero\":-2}")
        assertEquals(UiSettings.SPECTRUM_OFF, wild.spectrumStyle); assertEquals(1, wild.spectrumSpeed); assertEquals(0, wild.hero)
    }

    @Test fun pointHitTesting() {
        val xs = floatArrayOf(100f, 130f, 300f)
        val ys = floatArrayOf(50f, 50f, 50f)
        assertEquals(0, GraphMath.hit(xs, ys, 110f, 60f, 22f))
        assertEquals(1, GraphMath.hit(xs, ys, 118f, 50f, 22f))   // areas overlap: nearest
        assertEquals(2, GraphMath.hit(xs, ys, 322f, 72f, 22f))   // corner of the square touch area
        assertEquals(-1, GraphMath.hit(xs, ys, 323f, 50f, 22f))
        assertEquals(-1, GraphMath.hit(xs, ys, 100f, 90f, 22f))
    }

    @Test fun axisMappingRoundTrips() {
        assertEquals(0f, GraphMath.xFraction(20f), 1e-6f)
        assertEquals(1f, GraphMath.xFraction(20000f), 1e-6f)
        assertEquals(1000f, GraphMath.freqAt(GraphMath.xFraction(1000f)), .5f)
        assertEquals(.5f, GraphMath.yFraction(0f, 15f), 0f)
        assertEquals(6f, GraphMath.dbAt(GraphMath.yFraction(6f, 15f), 15f), 1e-4f)
    }

    @Test fun dragToGain() {
        assertEquals(5f, GraphMath.dragGain(3f, 1f, 3f), 0f)
        assertEquals(3f, GraphMath.dragGain(3f, -7f, -7f), 0f)          // no movement, no jump
        assertEquals(3.5f, GraphMath.dragGain(3f, 0f, .6f), 0f)         // half dB steps
        assertEquals(EqMath.MAX_DB, GraphMath.dragGain(10f, 0f, 9f), 0f)
        assertEquals(-EqMath.MAX_DB, GraphMath.dragGain(-10f, 0f, -9f), 0f)
    }

    @Test fun pointsAndResponseFollowTheBands() {
        val p = GraphMath.points(List(10) { it.toFloat() })
        assertEquals(10, p.size); assertEquals(1000f, p[5].freq, 0f); assertEquals(5f, p[5].gainDb, 0f); assertNull(p[5].q)
        val total = FloatArray(Grid.N) { it.toFloat() }
        assertEquals(total[17], GraphMath.responseAt(total, 1000f), 1e-4f)
        assertEquals(total[0], GraphMath.responseAt(total, 10f), 0f)
        assertEquals(total[Grid.N - 1], GraphMath.responseAt(total, 19000f), 0f)
        assertEquals(15f, GraphMath.range(floatArrayOf(-12f, 6f)), 0f)
        assertEquals(24f, GraphMath.range(floatArrayOf(-18f)), 0f)
    }

    @Test fun heroShapesStayWithinTheirCanvas() {
        for (shape in HeroShapes.NAMES.indices) for (i in 0 until 192) {
            val r = HeroShapes.radius(shape, i * (2 * PI.toFloat() / 192), 3f, 1f)
            assertTrue("shape $shape radius $r", r > .7f && r < 1.3f)
        }
    }
}
