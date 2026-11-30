package app.spaceeq

import app.spaceeq.core.*
import org.junit.Assert.*
import org.junit.Test

class DiagTest {
    @Test fun mappedValuesFollowTheSliders() {
        val p = Profile(SpaceConfig(controls = RoomPreset.HALL.controls.copy(decay = .72f), amount = 100, presetId = null), ToneConfig(bass = 50))
        val m = DiagJson.mapped(p)
        val r = m.getJSONObject("reverb")
        assertEquals(ReverbMath.effectiveDecayMs(p.space.controls), r.getInt("decayMs"))
        assertEquals(Grid.N, m.getJSONArray("eqBands").length())
        val b0 = m.getJSONArray("eqBands").getJSONObject(0)
        assertEquals(20.0, b0.getDouble("hz"), 0.01)
        assertEquals(b0.getDouble("userDb") + b0.getDouble("bassShelfDb"), b0.getDouble("appliedDb"), 0.01)
        assertEquals(true, m.getJSONObject("limiter").getBoolean("enabled"))
        assertEquals(DiagJson.ui(p).getJSONObject("sliderPercent").getInt("decay"), 72)
    }

    @Test fun offStagesAreReportedOff() {
        val m = DiagJson.mapped(Profile(SpaceConfig(amount = 0), ToneConfig(loudness = 0)))
        assertEquals("off", m.getString("reverb")); assertEquals("off", m.getString("virtualizer")); assertEquals("off", m.getString("loudnessMb"))
    }

    @Test fun changeDiffShowsUiAndMappedValues() {
        val a = Profile(); val b = a.copy(space = a.space.copy(controls = a.space.controls.copy(decay = .9f), presetId = null))
        val d = ChangeDiff.describe(a, b, DeviceClass.HEADPHONES)
        assertTrue(d.any { it.contains("ui controls.decay") })
        assertTrue(d.any { it.contains("mapped reverb.decayMs") })
        assertTrue(ChangeDiff.describe(a, a, DeviceClass.HEADPHONES).isEmpty())
    }

    @Test fun readbackComparison() {
        assertTrue(Diag.same(1.0, 1.04)); assertFalse(Diag.same(1.0, 1.5))
        val r = WriteRecord(0, 3, 10, "p", "Reverb", "decayTime", "2600", "0", "2000", true)
        assertTrue(r.line().contains("MISMATCH")); assertEquals(true, r.toJson().getBoolean("mismatch"))
    }

    @Test fun writeRecordsAreKept() {
        val before = Diag.writeRecords().size
        Diag.record(WriteRecord(1, 0, 1, "p", "E", "x", "1", "0", "1", false))
        assertEquals(before + 1, Diag.writeRecords().size)
    }

    @Test fun vizCentroidAndDb() {
        val wave = ByteArray(1024) { (128 + 40 * Math.sin(it * 0.2)).toInt().toByte() }
        val fft = ByteArray(1024)
        for (k in 1 until 512) { fft[2 * k] = (if (k == 20) 100 else 0).toByte() }
        val f = Viz.measure(wave, fft, 48000)
        assertTrue(f.rmsDb in -20f..-5f)
        assertEquals(20 * 24000f / 512f, f.centroid, 5f)
        assertTrue(Viz.measure(ByteArray(1024) { 128.toByte() }, fft, 48000).rmsDb < -60f)
    }

    @Test fun selfCheckDeltas() {
        val r = SelfCheckResult("Reverb", -30.0, -26.5, 2000.0, 1800.0, 40, "")
        assertEquals(3.5, r.deltaDb!!, 1e-9); assertEquals(-200.0, r.deltaHz!!, 1e-9)
        assertNull(SelfCheckResult("x", null, -1.0, null, null, 0, "").deltaDb)
    }
}
