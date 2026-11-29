package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test

class EqMathTest {
    @Test fun shapesAndDepth() {
        assertEquals(listOf(6f, 5f, 3.5f, 1.5f, 0f, -.5f, 0f, 1.8f, 4f, 6f), EqMath.shapeGains(EqShape.V, 100))
        assertEquals(List(10) { 0f }, EqMath.shapeGains(EqShape.V, 0))
        assertEquals(3f, EqMath.shapeGains(EqShape.V, 50)[0], 1e-4f)
        assertEquals(List(10) { 0f }, EqMath.shapeGains(EqShape.FLAT, 100))
        assertEquals(-2f, EqMath.shapeGains(EqShape.U, 100)[4], 1e-4f)
        assertEquals(6f, EqMath.shapeGains(EqShape.V, 250)[0], 1e-4f)
    }

    @Test fun clampSnapsToHalfDecibelsAndTwelve() {
        assertEquals(12f, EqMath.clampGain(30f), 0f); assertEquals(-12f, EqMath.clampGain(-99f), 0f)
        assertEquals(2.5f, EqMath.clampGain(2.6f), 0f); assertEquals(-3f, EqMath.clampGain(-3.2f), 0f)
    }

    @Test fun graphMappingRoundTripsAndClampsDragging() {
        val h = 190f; val pad = 14f
        for (g in listOf(-12f, -6f, -0.5f, 0f, 1.5f, 12f)) assertEquals(g, EqMath.yToGain(EqMath.gainToY(g, h, pad), h, pad), 0.01f)
        assertEquals(12f, EqMath.yToGain(-500f, h, pad), 0f)
        assertEquals(-12f, EqMath.yToGain(9999f, h, pad), 0f)
        assertEquals(0f, EqMath.yToGain(h / 2, h, pad), 0f)
        assertTrue(EqMath.gainToY(6f, h, pad) < EqMath.gainToY(-6f, h, pad))
    }

    @Test fun catmullRomEndsOnThePoints() {
        val xs = floatArrayOf(0f, 10f, 20f, 30f); val ys = floatArrayOf(5f, -3f, 8f, 0f)
        val s = EqMath.catmullRom(xs, ys)
        assertEquals(3, s.size)
        for (i in s.indices) { assertEquals(xs[i + 1], s[i].x, 1e-5f); assertEquals(ys[i + 1], s[i].y, 1e-5f) }
        // flat input stays flat
        val f = EqMath.catmullRom(floatArrayOf(0f, 1f, 2f), floatArrayOf(4f, 4f, 4f))
        assertTrue(f.all { it.c1y == 4f && it.c2y == 4f })
    }

    @Test fun bassShelfIsStrongestAtTheBottom() {
        assertEquals(5f, EqMath.shelfDb(120f, 10f), 1e-4f)
        assertTrue(EqMath.shelfDb(32f, 10f) > EqMath.shelfDb(250f, 10f))
        assertTrue(EqMath.shelfDb(16000f, 10f) < .1f)
        assertEquals(0f, EqMath.shelfDb(32f, 0f), 0f)
    }

    @Test fun bandEdgesAreSortedAndCoverTheSpectrum() {
        val e = EqMath.bandEdges()
        assertEquals(10, e.size); assertEquals(20000f, e.last(), 0f)
        for (i in 1 until e.size) assertTrue(e[i] > e[i - 1])
        assertEquals(Math.sqrt(32.0 * 64.0).toFloat(), e[0], 1e-3f)
        for (i in 0 until 10) assertTrue(e[i] > EqMath.FREQS[i])
    }

    @Test fun combinedGainIsBoundedAndIncludesBass() {
        val v = EqMath.shapeGains(EqShape.V, 100)
        val c = EqMath.combined(v, 10f)
        assertTrue(c.all { it in -15f..15f })
        assertTrue(c[0] > v[0] + 8f)
        assertEquals(v[9], c[9], .2f)
        assertEquals(15f, EqMath.combined(List(10) { 12f }, 10f)[0], 0f)
    }

    @Test fun preampOnlyWithoutLimiter() {
        val c = floatArrayOf(10f, 0f, -3f)
        assertEquals(0f, EqMath.preampDb(c, true), 0f)
        assertEquals(-5f, EqMath.preampDb(c, false), 0f)
        assertEquals(0f, EqMath.preampDb(floatArrayOf(-2f, -1f), false), 0f)
    }

    @Test fun loudnessAndBassScales() {
        assertEquals(0, EqMath.loudnessMb(0)); assertEquals(300, EqMath.loudnessMb(30)); assertEquals(1000, EqMath.loudnessMb(100))
        assertEquals(4f, EqMath.bassDb(40), 0f); assertEquals(10f, EqMath.bassDb(500), 0f)
    }
}
