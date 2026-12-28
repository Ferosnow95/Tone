package app.spaceeq.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The DynamicsProcessing band grid. Every EQ-like layer (user curve, bass shelf, AutoEQ profile, target curve,
 * tilts, imported DDC) is evaluated on this grid and the layers are summed in dB into the pre-EQ bands.
 * Bands are third-octave wide, so a feature narrower than that is averaged inside its band.
 */
object Grid {
    val CENTERS = floatArrayOf(
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f,
        630f, 800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f,
    )
    val N = CENTERS.size
    /** Upper band edges (what DynamicsProcessing takes as cutoff): geometric means of neighbours, last band reaches 20 kHz. */
    val EDGES = FloatArray(N) { i -> if (i == N - 1) 20000f else sqrt(CENTERS[i] * CENTERS[i + 1]) }
    fun lowerEdge(i: Int): Float = if (i == 0) CENTERS[0] / sqrt(CENTERS[1] / CENTERS[0]) else EDGES[i - 1]

    /** Mean of [f] (dB) over five log-spaced points inside each band. */
    fun bandAverage(f: (Float) -> Float): FloatArray = FloatArray(N) { i ->
        val lo = lowerEdge(i); val hi = EDGES[i]
        var s = 0f
        for (k in 0 until 5) s += f(lo * (hi / lo).pow((k + .5f) / 5f))
        s / 5f
    }
    fun zeros() = FloatArray(N)
    fun label(i: Int): String = CENTERS[i].let { if (it >= 1000f) "${(it / 1000f).let { k -> if (k == k.toInt().toFloat()) k.toInt().toString() else "%.1f".format(k) }}k" else if (it == it.toInt().toFloat()) it.toInt().toString() else "%.1f".format(it) }
}

// ---------------------------------------------------------------- biquads

enum class FilterType(val label: String) { PK("Peak"), LSC("Low shelf"), HSC("High shelf") }

data class ParamFilter(val type: FilterType, val fc: Float, val gainDb: Float, val q: Float, val enabled: Boolean = true)

object Biquad {
    const val FS = 48000.0

    /** RBJ cookbook coefficients (b0, b1, b2, a1, a2), normalised by a0, standard convention H = B(z)/(1 + a1 z^-1 + a2 z^-2). */
    fun coeffs(type: FilterType, fc: Float, gainDb: Float, q: Float, fs: Double = FS): DoubleArray {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2 * PI * fc.coerceIn(1f, (fs / 2.2).toFloat()) / fs
        val c = cos(w0); val alpha = sin(w0) / (2 * q.coerceIn(0.05f, 30f))
        val sa = 2 * sqrt(a) * alpha
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        when (type) {
            FilterType.PK -> { b0 = 1 + alpha * a; b1 = -2 * c; b2 = 1 - alpha * a; a0 = 1 + alpha / a; a1 = -2 * c; a2 = 1 - alpha / a }
            FilterType.LSC -> {
                b0 = a * ((a + 1) - (a - 1) * c + sa); b1 = 2 * a * ((a - 1) - (a + 1) * c); b2 = a * ((a + 1) - (a - 1) * c - sa)
                a0 = (a + 1) + (a - 1) * c + sa; a1 = -2 * ((a - 1) + (a + 1) * c); a2 = (a + 1) + (a - 1) * c - sa
            }
            FilterType.HSC -> {
                b0 = a * ((a + 1) + (a - 1) * c + sa); b1 = -2 * a * ((a - 1) + (a + 1) * c); b2 = a * ((a + 1) + (a - 1) * c - sa)
                a0 = (a + 1) - (a - 1) * c + sa; a1 = 2 * ((a - 1) - (a + 1) * c); a2 = (a + 1) - (a - 1) * c - sa
            }
        }
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** Magnitude in dB of (b0 + b1 z^-1 + b2 z^-2) / (1 + a1 z^-1 + a2 z^-2) at [f]. */
    fun magDb(k: DoubleArray, f: Float, fs: Double = FS): Float {
        val w = 2 * PI * f / fs
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = k[0] + k[1] * c1 + k[2] * c2; val ni = -(k[1] * s1 + k[2] * s2)
        val dr = 1 + k[3] * c1 + k[4] * c2; val di = -(k[3] * s1 + k[4] * s2)
        val num = nr * nr + ni * ni; val den = dr * dr + di * di
        if (den <= 1e-30 || num <= 1e-30) return if (num <= 1e-30) -120f else 120f
        // wide limits: a .vdc may carry its whole level as one tiny gain section
        return (10 * log10(num / den)).toFloat().coerceIn(-300f, 300f)
    }

    fun magDb(fl: ParamFilter, f: Float): Float = magDb(coeffs(fl.type, fl.fc, fl.gainDb, fl.q), f)

    /** Poles inside the unit circle for 1 + a1 z^-1 + a2 z^-2. */
    fun stable(a1: Double, a2: Double) = abs(a2) < 1.0 + 1e-6 && abs(a1) < 1.0 + a2 + 1e-6

    /** Sum of the filters (dB) averaged inside each grid band. */
    fun toGrid(filters: List<ParamFilter>): FloatArray {
        val active = filters.filter { it.enabled && it.gainDb != 0f }
        if (active.isEmpty()) return Grid.zeros()
        val ks = active.map { coeffs(it.type, it.fc, it.gainDb, it.q) }
        return Grid.bandAverage { f -> var s = 0f; for (k in ks) s += magDb(k, f); s }
    }
}

// ---------------------------------------------------------------- AutoEQ

data class AutoEqProfile(
    val name: String, val source: String, val path: String,
    val preampDb: Float, val filters: List<ParamFilter>,
    /** Set once the user has changed anything after the import. */
    val edited: Boolean = false,
) {
    val label get() = if (edited) "$name (edited)" else name
    fun withFilters(f: List<ParamFilter>, pre: Float = preampDb) = copy(filters = f, preampDb = pre, edited = true)
}

data class AutoEqEntry(val name: String, val rawPath: String, val source: String, val form: String, val detail: String) {
    val path get() = Pct.decode(rawPath)
    val label get() = name
    val sub get() = listOf(source, detail.ifBlank { form }).filter { it.isNotBlank() }.joinToString(" · ")
}

object Pct {
    fun decode(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) { out.write(hex); i += 3; continue }
            }
            out.write(ch.toString().toByteArray(Charsets.UTF_8)); i++
        }
        return out.toString("UTF-8")
    }
    fun encode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if ((c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code) || (c in '0'.code..'9'.code) || c.toChar() in "-_.~()") sb.append(c.toChar())
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }
}

object AutoEqParser {
    private val PREAMP = Regex("""Preamp\s*:\s*(-?[\d.]+)\s*dB""", RegexOption.IGNORE_CASE)
    private val FILTER = Regex(
        """Filter\s*\d*\s*:\s*(ON|OFF)\s+([A-Za-z]+)\s+Fc\s+(-?[\d.]+)\s*Hz(?:\s+Gain\s+(-?[\d.]+)\s*dB)?(?:\s+Q\s+(-?[\d.]+))?""",
        RegexOption.IGNORE_CASE,
    )
    private fun type(s: String): FilterType? = when (s.uppercase()) {
        "PK", "PEQ", "PEAK" -> FilterType.PK
        "LSC", "LS", "LSQ" -> FilterType.LSC
        "HSC", "HS", "HSQ" -> FilterType.HSC
        else -> null
    }

    /** Parses an AutoEq ParametricEQ.txt: a Preamp line and Filter lines (PK, LSC, HSC). Null when no filter was found. */
    fun parse(text: String): Pair<Float, List<ParamFilter>>? {
        val pre = PREAMP.find(text)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val filters = FILTER.findAll(text).mapNotNull { m ->
            val t = type(m.groupValues[2]) ?: return@mapNotNull null
            val fc = m.groupValues[3].toFloatOrNull() ?: return@mapNotNull null
            val g = m.groupValues[4].toFloatOrNull() ?: 0f
            val q = m.groupValues[5].toFloatOrNull() ?: if (t == FilterType.PK) 1f else 0.707f
            ParamFilter(t, fc, g, q, m.groupValues[1].equals("ON", true))
        }.toList()
        return if (filters.isEmpty()) null else pre to filters
    }

    private val LINE = Regex("""^- \[(.+?)\]\(\./(.+?)\) by (.+)$""")

    /** Parses results/INDEX.md of the AutoEq repository. */
    fun parseIndex(md: String): List<AutoEqEntry> = md.lineSequence().mapNotNull { line ->
        val m = LINE.matchEntire(line.trim()) ?: return@mapNotNull null
        val raw = m.groupValues[2]
        val parts = raw.split('/')
        if (parts.size < 3) return@mapNotNull null
        val by = m.groupValues[3]
        val source = by.substringBefore(" on ").trim()
        val detail = if (" on " in by) by.substringAfter(" on ").trim() else ""
        AutoEqEntry(m.groupValues[1], raw, source, Pct.decode(parts[1]), detail)
    }.toList()

    /** Every query word must appear in the name or source, ranked by shorter names first. */
    fun search(all: List<AutoEqEntry>, query: String, limit: Int = Int.MAX_VALUE): List<AutoEqEntry> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return all.take(limit)
        return all.filter { e -> val hay = (e.name + " " + e.source + " " + e.form).lowercase(); words.all { it in hay } }
            .sortedBy { it.name.length }.take(limit)
    }

    private const val BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    const val INDEX_URL = BASE + "INDEX.md"
    fun profileUrl(e: AutoEqEntry): String = BASE + e.rawPath + "/" + Pct.encode(Pct.decode(e.rawPath.substringAfterLast('/')) + " ParametricEQ.txt")
}

// ---------------------------------------------------------------- targets, tilts, bass

/**
 * Tonal targets. Curves are small parametric approximations of the published shapes, relative to flat.
 * AutoEq profiles are fitted to a Harman target, so with a profile active a target contributes only its difference to Harman.
 */
enum class TargetCurve(val label: String) {
    OFF("Off"), NEUTRAL("Neutral"), HARMAN("Harman"), HARMAN_BASS("Harman + bass");

    val filters: List<ParamFilter> get() = when (this) {
        OFF, NEUTRAL -> emptyList()
        HARMAN -> HARMAN_FILTERS
        HARMAN_BASS -> HARMAN_FILTERS + ParamFilter(FilterType.LSC, 85f, 3f, 0.7f)
    }
    companion object {
        val HARMAN_FILTERS = listOf(
            ParamFilter(FilterType.LSC, 105f, 4.5f, 0.7f), ParamFilter(FilterType.PK, 3000f, 1.5f, 1.0f), ParamFilter(FilterType.HSC, 9000f, -2.5f, 0.7f),
        )
        private val cache = HashMap<TargetCurve, FloatArray>()
        @Synchronized fun curve(t: TargetCurve): FloatArray = cache.getOrPut(t) { Biquad.toGrid(t.filters) }
    }
}

object Layers {
    const val TILT_MAX = 6f
    const val BASS_FREQ_MIN = 40; const val BASS_FREQ_MAX = 250; const val BASS_FREQ_DEFAULT = 120

    /** The ten user points on the grid, as a Catmull-Rom spline over octave index (the curve the graph draws); flat outside 32 Hz to 16 kHz. */
    fun userCurve(g: List<Float>): FloatArray = FloatArray(Grid.N) { n ->
        val t = log2(Grid.CENTERS[n] / EqMath.FREQS[0]).coerceIn(0f, 9f)
        val i = min(t.toInt(), 8); val u = t - i
        val p0 = g[max(i - 1, 0)]; val p1 = g[i]; val p2 = g[i + 1]; val p3 = g[min(i + 2, 9)]
        (0.5f * ((2 * p1) + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u * u + (-p0 + 3 * p1 - 3 * p2 + p3) * u * u * u))
    }

    /** First-order low shelf with the corner at [freq] (half the boost there). */
    fun bassShelf(boostDb: Float, freq: Int): FloatArray = FloatArray(Grid.N) { EqMath.shelfDb(Grid.CENTERS[it], boostDb, freq.toFloat()) }

    /** Wide tilts: bass tilt is a low shelf around 250 Hz, treble tilt a high shelf around 4 kHz (first order, so gentle). */
    fun tilt(bassTiltDb: Float, trebleTiltDb: Float): FloatArray = FloatArray(Grid.N) { i ->
        val f = Grid.CENTERS[i]
        val tr = (f / 4000f).let { it * it / (1f + it * it) }
        EqMath.shelfDb(f, bassTiltDb, 250f) + trebleTiltDb * tr
    }

    /** TargetCurve contribution; with an AutoEq profile it is relative to Harman (what those profiles already contain). */
    fun target(t: TargetCurve, withAutoEq: Boolean): FloatArray {
        if (t == TargetCurve.OFF) return Grid.zeros()
        val c = TargetCurve.curve(t)
        if (!withAutoEq) return c.copyOf()
        val h = TargetCurve.curve(TargetCurve.HARMAN)
        return FloatArray(Grid.N) { c[it] - h[it] }
    }

    /** Analog warmth (after the compressor): low-mid lift and a slight high-shelf rolloff. */
    fun warmth(amount: Float): List<ParamFilter> =
        if (amount <= 0f) emptyList() else listOf(
            ParamFilter(FilterType.PK, 250f, 2.5f * amount, 0.8f), ParamFilter(FilterType.LSC, 90f, 1.0f * amount, 0.7f),
            ParamFilter(FilterType.HSC, 8000f, -2.5f * amount, 0.7f),
        )

    fun add(a: FloatArray, b: FloatArray?) { if (b != null) for (i in a.indices) a[i] += b[i] }
}

/** Per-layer curves on the grid and their sum, for the plan, the diagnostics export and the UI curve. */
class EqBreakdown(
    val user: FloatArray, val bass: FloatArray, val autoEq: FloatArray, val target: FloatArray, val tilt: FloatArray, val ddc: FloatArray,
    val sum: FloatArray, val clamped: FloatArray, val autoPreampDb: Float, val ddcPreampDb: Float, val preampDb: Float,
    val parametric: FloatArray = Grid.zeros(),
)

object EqLayers {
    const val MIN_DB = -24f; const val MAX_DB = 15f

    fun compute(p: Profile, auto: AutoEqProfile?, caps: DeviceCaps = DeviceCaps.current(), ddcOverride: DdcData? = null): EqBreakdown {
        val sw = p.switches; val t = p.tone
        // parametric mode takes the place of the ten sliders
            val user = if (sw.eqOn && !p.fx.parametric.on) Layers.userCurve(t.gains) else Grid.zeros()
        val bass = if (sw.bassOn) Layers.bassShelf(EqMath.bassDb(t.bass), t.bassFreq) else Grid.zeros()
        val a = auto?.takeIf { sw.autoEqOn }
        val autoC = a?.let { Biquad.toGrid(it.filters) } ?: Grid.zeros()
        val target = if (sw.tone) Layers.target(t.target, a != null) else Grid.zeros()
        val tilt = if (sw.tone) Layers.tilt(t.bassTilt, t.trebleTilt) else Grid.zeros()
        val ddc = (ddcOverride ?: t.ddc)?.takeIf { sw.ddcOn && it.gains.size == Grid.N }
        val ddcC = ddc?.gains?.toFloatArray() ?: Grid.zeros()
        val para = if (sw.eqOn && p.fx.parametric.on) Parametric.toGrid(p.fx.parametric) else Grid.zeros()
        return finish(user, bass, autoC, target, tilt, ddcC, a?.preampDb ?: 0f, ddc?.preampDb ?: 0f, t.limiter || (sw.compOn && t.night), caps, para)
    }

    fun finish(user: FloatArray, bass: FloatArray, auto: FloatArray, target: FloatArray, tilt: FloatArray, ddc: FloatArray,
               autoPre: Float, ddcPre: Float, limiter: Boolean, caps: DeviceCaps = DeviceCaps.current(),
               parametric: FloatArray = Grid.zeros()): EqBreakdown {
        val sum = FloatArray(Grid.N)
        for (l in listOf(user, bass, auto, target, tilt, ddc, parametric)) Layers.add(sum, l)
        val lo = max(MIN_DB, caps.dpMinDb); val hi = min(MAX_DB, caps.dpMaxDb)
        val clamped = FloatArray(Grid.N) { sum[it].coerceIn(lo, hi) }
        // the AutoEq / DDC preamps already make room for their own boosts; only what is left over needs a cut when no limiter runs
        val net = max(0f, clamped.max() + autoPre + ddcPre)
        val pre = autoPre + ddcPre + (if (limiter) 0f else -0.5f * net)
        return EqBreakdown(user, bass, auto, target, tilt, ddc, sum, clamped, autoPre, ddcPre, pre, parametric)
    }
}

// ---------------------------------------------------------------- DDC import

/** An imported ViPER DDC reduced to the DP band grid. */
data class DdcData(val name: String, val sampleRate: Int, val sections: Int, val gains: List<Float>,
                   /** The .vdc text for the capture engine's own DDC; empty when only the sampled curve can be used. */
                   val text: String = "") {
    /** Cut equal to the highest boost so the correction never clips. */
    val preampDb: Float get() = -max(0f, gains.maxOrNull() ?: 0f)
}

/**
 * .vdc files hold lines "SR_44100:c,c,c..." and "SR_48000:..." with five coefficients per biquad section
 * (b0 b1 b2 a1 a2). The response of the cascade is evaluated at the band positions of the DP grid and written
 * as the band gains. That is an approximation: DP bands are third-octave steps, so sharp notches, group delay
 * and phase are lost, and only the magnitude survives.
 *
 * Real .vdc files use the feedback form: y[n] = b0 x[n] + b1 x[n-1] + b2 x[n-2] + a1 y[n-1] + a2 y[n-2], so the
 * denominator is 1 - a1 z^-1 - a2 z^-2 (a1 is about +1.99 and a2 about -0.99 for a low-frequency section). The other
 * sign reading is only used when it alone gives stable sections.
 */
object DdcParser {
    private const val MAX_NATIVE_TEXT = 100_000
    private val SR = Regex("""^\s*SR_(\d+)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun parse(name: String, text: String): DdcData? {
        val sets = LinkedHashMap<Int, DoubleArray>()
        for (line in text.lineSequence()) {
            val m = SR.matchEntire(line.trim()) ?: continue
            val v = m.groupValues[2].split(',', ' ', '\t', ';').mapNotNull { it.trim().toDoubleOrNull() }
            if (v.size >= 5) sets[m.groupValues[1].toInt()] = v.toDoubleArray()
        }
        if (sets.isEmpty()) return null
        val sr = if (48000 in sets) 48000 else if (44100 in sets) 44100 else sets.keys.first()
        val c = sets.getValue(sr)
        val n = c.size / 5
        val secs = List(n) { c.copyOfRange(it * 5, it * 5 + 5) }
        val stdOk = secs.all { Biquad.stable(it[3], it[4]) }
        val negOk = secs.all { Biquad.stable(-it[3], -it[4]) }
        // Checked against the 940 files in the jadilson12 and programminghoch10 collections: 1870 of 1880 sections are stable
        // only in the feedback form, the other 10 sit exactly on the unit circle (a2 = -1, e.g. a DC notch, accepted by the tolerance in stable()).
        // So the feedback form is the default; the standard form is used only when it is the only stable reading.
        if (!stdOk && !negOk) return null
        val negate = negOk
        val ks = secs.map { if (negate) doubleArrayOf(it[0], it[1], it[2], -it[3], -it[4]) else it }
        val gains = Grid.bandAverage { f -> var s = 0f; for (k in ks) s += Biquad.magDb(k, f, sr.toDouble()); s }
        // deep stop bands (a steep low-pass) are fine; a huge boost means the file is not what it seems
        if (gains.any { it.isNaN() || it > 60f }) return null
        // the native parser needs both rates and reads the feedback form only
        val native = negate && 44100 in sets && 48000 in sets && text.length <= MAX_NATIVE_TEXT
        return DdcData(name, sr, n, gains.map { (it.coerceAtLeast(-60f) * 10).toInt() / 10f }, if (native) text else "")
    }
}

// ---------------------------------------------------------------- multiband compressor, dynamic bass

data class MbcBandPlan(
    val enabled: Boolean, val cutoffHz: Float, val attackMs: Float, val releaseMs: Float, val ratio: Float, val thresholdDb: Float,
    val kneeDb: Float, val noiseGateDb: Float, val expanderRatio: Float, val preGainDb: Float, val postGainDb: Float,
) {
    companion object {
        fun off(cutoff: Float) = MbcBandPlan(false, cutoff, 20f, 200f, 1f, 0f, 0f, -90f, 1f, 0f, 0f)
    }
}

data class MbcPlan(val on: Boolean, val bands: List<MbcBandPlan>) {
    companion object { val OFF = MbcPlan(false, MbcMath.CUTOFFS.map { MbcBandPlan.off(it) }) }
}

data class LimiterCfg(val attackMs: Float, val releaseMs: Float, val ratio: Float, val thresholdDb: Float, val postGainDb: Float) {
    companion object {
        val DEFAULT = LimiterCfg(Limiter.ATTACK, Limiter.RELEASE, Limiter.RATIO, Limiter.THRESHOLD, Limiter.POST_GAIN)
        val NIGHT = LimiterCfg(1f, 60f, 20f, -3f, 0f)
    }
}

object MbcMath {
    /** Upper band edges: low (bass), low-mid, high-mid, high. */
    val CUTOFFS = floatArrayOf(140f, 1000f, 5000f, 20000f)
    const val MAX_DYN_BASS_DB = 10f

    /** Static gain of a downward compressor with a hard-ish knee (knee ignored): output minus input level. */
    fun staticGainDb(inDb: Float, preDb: Float, thr: Float, ratio: Float, postDb: Float): Float {
        val x = inDb + preDb
        val y = if (x <= thr) x else thr + (x - thr) / ratio
        return y - inDb + postDb
    }

    /**
     * Dynamic bass: the low band is lifted by [boostDb] before a 3:1 compressor whose threshold is chosen so the lift is
     * fully compressed away at -6 dBFS: thr = (boost - 6 + 6 R) / (1 - R) with R = 3, i.e. -(boost + 12) / 2.
     * Quiet bass gets the whole boost, bass near full scale gets none, so loud material is not overdriven.
     */
    fun dynBass(boostDb: Float): MbcBandPlan {
        val b = boostDb.coerceIn(0f, MAX_DYN_BASS_DB)
        return MbcBandPlan(true, CUTOFFS[0], 20f, 250f, 3f, -(b + 12f) / 2f, 4f, -90f, 1f, b, 0f)
    }

    private fun makeup(thr: Float, ratio: Float, factor: Float) = (factor * (-6f - thr) * (1f - 1f / ratio)).coerceIn(0f, 18f)

    /** General multiband compressor, [a] 0..1. Makeup lifts what the compressor takes off so quiet parts come up. */
    fun comp(band: Int, a: Float): MbcBandPlan {
        val thr = -18f - 14f * a; val ratio = 1.5f + 2.5f * a
        val (atk, rel) = when (band) { 0 -> 30f to 300f; 1 -> 15f to 220f; 2 -> 10f to 160f; else -> 5f to 120f }
        return MbcBandPlan(true, CUTOFFS[band], atk, rel, ratio, thr, 6f, -90f, 1f, 0f, makeup(thr, ratio, .5f))
    }

    /** Night mode: strong 4/5:1 compression from -36 dB with a lot of makeup and a gate that stops the noise floor coming up. */
    fun night(band: Int): MbcBandPlan {
        val thr = -36f; val ratio = if (band == 0) 4f else 5f
        val (atk, rel) = when (band) { 0 -> 25f to 300f; 1 -> 10f to 240f; 2 -> 6f to 180f; else -> 3f to 120f }
        return MbcBandPlan(true, CUTOFFS[band], atk, rel, ratio, thr, 10f, -75f, 2f, 0f, makeup(thr, ratio, .5f))
    }

    /** Warmth: a very soft, slow 1.2 to 1.8:1 compressor on the two middle bands (opto-style levelling). */
    fun soft(band: Int, w: Float): MbcBandPlan {
        val thr = -24f; val ratio = 1.2f + .6f * w
        return MbcBandPlan(true, CUTOFFS[band], 25f, 300f, ratio, thr, 12f, -90f, 1f, 0f, makeup(thr, ratio, .3f))
    }

    /**
     * Chooses, per band, Night over the compressor over warmth. Dynamic bass owns the low band unless a compressor
     * is active there, in which case half of its boost is added as makeup.
     */
    fun build(dynBassDb: Float, compAmount: Float, night: Boolean, warmth: Float): MbcPlan {
        val bands = List(CUTOFFS.size) { i ->
            val base = when {
                night -> night(i)
                compAmount > 0f -> comp(i, compAmount.coerceIn(0f, 1f))
                else -> null
            }
            when {
                i == 0 && dynBassDb > 0f -> base?.let { it.copy(postGainDb = it.postGainDb + dynBassDb * .5f) } ?: dynBass(dynBassDb)
                base != null -> base
                (i == 1 || i == 2) && warmth > 0f -> soft(i, warmth)
                else -> MbcBandPlan.off(CUTOFFS[i])
            }
        }
        return MbcPlan(bands.any { it.enabled }, bands)
    }
}

// ---------------------------------------------------------------- balance

object Balance {
    const val FLOOR_DB = -60f
    /** Balance -100 (left) .. 100 (right) as input gains (left, right): the far channel is attenuated, the near one stays at 0 dB. */
    fun gains(balance: Int): FloatArray {
        val b = balance.coerceIn(-100, 100) / 100f
        fun att(x: Float) = if (x <= 0f) 0f else if (x >= 1f) FLOOR_DB else (20f * log10(1f - x)).coerceAtLeast(FLOOR_DB)
        return floatArrayOf(att(b), att(-b))
    }
}

// ---------------------------------------------------------------- effect styles

/** One-tap presets made of the existing effects: reverb room, virtualizer, and a few tone settings. */
data class EffectStyle(val id: String, val label: String, val blurb: String, val apply: (Profile) -> Profile)

val EFFECT_STYLES = listOf(
    EffectStyle("depth", "Wide stage", "Wide, deep virtual stage") { p ->
        p.copy(
            space = SpaceConfig(RoomPreset.STUDIO, RoomPreset.STUDIO.controls.copy(size = .55f, decay = .35f, wet = .28f, damping = .55f), VirtMode.AUTO, 1.0f, 72, null),
            tone = p.tone.copy(trebleTilt = 0.5f, bassTilt = 0f),
            switches = p.switches.copy(space = true, reverb = true, virtualizer = true),
        )
    },
    EffectStyle("club", "Club", "Tight, punchy low end") { p ->
        p.copy(
            space = SpaceConfig(RoomPreset.SMALL_ROOM, RoomPreset.SMALL_ROOM.controls.copy(size = .25f, decay = .22f, wet = .30f, damping = .6f), VirtMode.AUTO, .45f, 45, null),
            tone = p.tone.copy(bass = 65, bassFreq = 80, dynBass = 55, loudness = 40, limiter = true, bassTilt = 1f, trebleTilt = 0f),
            switches = p.switches.copy(space = true, reverb = true, virtualizer = true, tone = true, bass = true, dynBass = true, loudness = true),
        )
    },
    EffectStyle("live", "Live stage", "Big room, bright and open") { p ->
        p.copy(
            space = SpaceConfig(RoomPreset.LARGE_HALL, RoomPreset.LARGE_HALL.controls.copy(size = .85f, decay = .62f, wet = .62f, preDelay = .45f, damping = .35f), VirtMode.AUTO, .9f, 75, null),
            tone = p.tone.copy(bass = 40, bassFreq = 110, trebleTilt = 1.5f, bassTilt = 0f, warmth = 0),
            switches = p.switches.copy(space = true, reverb = true, virtualizer = true),
        )
    },
    EffectStyle("intimate", "Intimate", "Close, warm, small room") { p ->
        p.copy(
            space = SpaceConfig(RoomPreset.SMALL_ROOM, RoomPreset.SMALL_ROOM.controls.copy(size = .2f, decay = .25f, wet = .32f, damping = .8f), VirtMode.AUTO, .3f, 35, null),
            tone = p.tone.copy(bass = 30, bassFreq = 140, warmth = 50, bassTilt = 1f, trebleTilt = -0.5f),
            switches = p.switches.copy(space = true, reverb = true, virtualizer = true, tone = true, warmth = true),
        )
    },
)
