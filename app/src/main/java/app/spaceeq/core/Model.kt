package app.spaceeq.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------------------------------------------------------------- reverb

/** User-facing reverb controls, each 0..1. */
data class ReverbControls(
    val size: Float, val decay: Float, val wet: Float,
    val preDelay: Float, val damping: Float, val density: Float,
)

/** Full EnvironmentalReverb settings in the units the effect expects (millibels, ms, permille). */
data class ReverbParams(
    val roomMb: Int, val roomHfMb: Int, val decayMs: Int, val decayHfRatio: Int,
    val reflectionsMb: Int, val reflectionsDelayMs: Int, val reverbMb: Int, val reverbDelayMs: Int,
    val diffusion: Int, val density: Int,
)

enum class RoomPreset(val label: String, val controls: ReverbControls) {
    STUDIO("Studio", ReverbControls(.25f, .30f, .45f, .10f, .50f, .80f)),
    SMALL_ROOM("Small room", ReverbControls(.15f, .20f, .40f, .05f, .60f, .70f)),
    HALL("Hall", ReverbControls(.60f, .63f, .70f, .35f, .40f, .90f)),
    LARGE_HALL("Large hall", ReverbControls(.80f, .78f, .75f, .55f, .35f, 1.0f)),
    CATHEDRAL("Cathedral", ReverbControls(1.0f, .92f, .85f, .80f, .25f, 1.0f)),
    PLATE("Plate", ReverbControls(.45f, .55f, .65f, .0f, .05f, 1.0f)),
}

object ReverbMath {
    const val OFF_MB = -9000
    fun decayMs(decay: Float): Int = (300.0 * 30.0.pow(decay.coerceIn(0f, 1f).toDouble())).roundToInt()
    /** Wet slider (after Space amount) to reverb level in millibels: 0 .. -40 dB, silent at 0. */
    fun wetMb(wet: Float): Int {
        val w = wet.coerceIn(0f, 1f)
        return if (w <= 0.01f) OFF_MB else (-4000.0 * (1.0 - w).pow(2)).roundToInt()
    }
    fun wetDb(wet: Float): Float = wetMb(wet) / 100f

    fun toParams(c: ReverbControls, amount: Float): ReverbParams {
        val wet = c.wet * amount.coerceIn(0f, 1f)
        val size = c.size.coerceIn(0f, 1f)
        val damp = c.damping.coerceIn(0f, 1f)
        return ReverbParams(
            roomMb = -(1000 - 700 * size).roundToInt(),
            roomHfMb = -(damp * 4000).roundToInt(),
            decayMs = decayMs(c.decay),
            decayHfRatio = (1000 * (1.2f - 0.8f * damp)).roundToInt().coerceIn(100, 2000),
            reflectionsMb = -(600 + 900 * size).roundToInt(),
            reflectionsDelayMs = (4 + 66 * size).roundToInt().coerceIn(0, 300),
            reverbMb = wetMb(wet),
            reverbDelayMs = (c.preDelay.coerceIn(0f, 1f) * 100).roundToInt().coerceIn(0, 100),
            diffusion = (c.density.coerceIn(0f, 1f) * 1000).roundToInt(),
            density = (c.density.coerceIn(0f, 1f) * 1000).roundToInt(),
        )
    }

    fun inRange(p: ReverbParams) =
        p.roomMb in -9000..0 && p.roomHfMb in -9000..0 && p.decayMs in 100..20000 && p.decayHfRatio in 100..2000 &&
            p.reflectionsMb in -9000..1000 && p.reflectionsDelayMs in 0..300 && p.reverbMb in -9000..2000 &&
            p.reverbDelayMs in 0..100 && p.diffusion in 0..1000 && p.density in 0..1000

    fun sizeLabel(size: Float) = when { size < .2f -> "Tiny"; size < .4f -> "Small"; size < .65f -> "Medium"; size < .85f -> "Large"; else -> "Huge" }
}

// ---------------------------------------------------------------- virtualizer

enum class VirtMode(val label: String) { HEADPHONES("Headphones"), SPEAKER("Speaker"), OFF("Off") }

data class VirtParams(val binaural: Boolean, val strength: Int)

object VirtMath {
    fun toParams(mode: VirtMode, strength: Float, amount: Float): VirtParams? {
        if (mode == VirtMode.OFF) return null
        val s = (strength.coerceIn(0f, 1f) * amount.coerceIn(0f, 1f) * 1000).roundToInt()
        if (s <= 0) return null
        return VirtParams(mode == VirtMode.HEADPHONES, s)
    }
}

// ---------------------------------------------------------------- space presets

data class SpacePreset(
    val id: String, val label: String, val room: RoomPreset, val controls: ReverbControls,
    val virtMode: VirtMode, val virtStrength: Float, val amount: Int,
)

val SPACE_PRESETS = listOf(
    SpacePreset("intimate", "Intimate", RoomPreset.SMALL_ROOM, RoomPreset.SMALL_ROOM.controls.copy(wet = .5f), VirtMode.HEADPHONES, .4f, 40),
    SpacePreset("studio", "Studio", RoomPreset.STUDIO, RoomPreset.STUDIO.controls, VirtMode.HEADPHONES, .55f, 55),
    SpacePreset("concert", "Concert hall", RoomPreset.HALL, RoomPreset.HALL.controls, VirtMode.HEADPHONES, .85f, 68),
    SpacePreset("open", "Open air", RoomPreset.LARGE_HALL, ReverbControls(.9f, .35f, .30f, .60f, .70f, .50f), VirtMode.HEADPHONES, 1.0f, 50),
)

data class SpaceConfig(
    val room: RoomPreset = RoomPreset.HALL,
    val controls: ReverbControls = RoomPreset.HALL.controls,
    val virtMode: VirtMode = VirtMode.HEADPHONES,
    val virtStrength: Float = .85f,
    val amount: Int = 68,
    val presetId: String? = "concert",
) {
    val presetLabel get() = SPACE_PRESETS.firstOrNull { it.id == presetId }?.label ?: "Custom"
    fun withPreset(p: SpacePreset) = SpaceConfig(p.room, p.controls, p.virtMode, p.virtStrength, p.amount, p.id)
    fun custom(c: SpaceConfig = this) = c.copy(presetId = null)
}

// ---------------------------------------------------------------- tone / EQ

enum class EqShape(val label: String) { V("V-shape"), U("U-shape"), FLAT("Flat"), CUSTOM("Custom") }

data class ToneConfig(
    val shape: EqShape = EqShape.V,
    val base: EqShape = EqShape.V,
    val depth: Int = 60,
    val gains: List<Float> = EqMath.shapeGains(EqShape.V, 60),
    val bass: Int = 40,
    val loudness: Int = 30,
    val limiter: Boolean = true,
)

object EqMath {
    val FREQS = floatArrayOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS = listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val MAX_DB = 12f
    private val V = floatArrayOf(6f, 5f, 3.5f, 1.5f, 0f, -.5f, 0f, 1.8f, 4f, 6f)
    private val U = floatArrayOf(5f, 3f, 1f, -1f, -2f, -2f, -1f, 1f, 3f, 5f)

    fun shapeGains(shape: EqShape, depth: Int): List<Float> {
        val base = when (shape) { EqShape.V -> V; EqShape.U -> U; else -> FloatArray(10) }
        val d = depth.coerceIn(0, 100) / 100f
        return base.map { (it * d * 10).roundToInt() / 10f }
    }

    /** Snap to 0.5 dB and clamp to +-12 dB. */
    fun clampGain(g: Float): Float = ((g * 2).roundToInt() / 2f).coerceIn(-MAX_DB, MAX_DB)

    /** Graph coordinates: y=0 is the top; pad keeps the +-12 dB rails inside the canvas. */
    fun gainToY(g: Float, h: Float, pad: Float): Float = h / 2f - g / MAX_DB * (h / 2f - pad)
    fun yToGain(y: Float, h: Float, pad: Float): Float =
        clampGain((h / 2f - y.coerceIn(pad, h - pad)) / (h / 2f - pad) * MAX_DB)

    /** One cubic segment: control point 1, control point 2, end point (start is the previous end). */
    data class Seg(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float)

    /** Catmull-Rom spline through the points as cubic Beziers (tension 1/6, end points duplicated). */
    fun catmullRom(xs: FloatArray, ys: FloatArray): List<Seg> {
        val n = xs.size
        return (0 until n - 1).map { i ->
            val a = maxOf(i - 1, 0); val d = minOf(i + 2, n - 1)
            Seg(
                xs[i] + (xs[i + 1] - xs[a]) / 6f, ys[i] + (ys[i + 1] - ys[a]) / 6f,
                xs[i + 1] - (xs[d] - xs[i]) / 6f, ys[i + 1] - (ys[d] - ys[i]) / 6f,
                xs[i + 1], ys[i + 1],
            )
        }
    }

    fun bassDb(v: Int) = v.coerceIn(0, 100) / 10f
    fun loudnessDb(v: Int) = v.coerceIn(0, 100) / 10f
    fun loudnessMb(v: Int) = (loudnessDb(v) * 100).roundToInt()

    /** Low shelf response (first order, corner ~120 Hz) evaluated at a band centre. */
    fun shelfDb(freq: Float, boostDb: Float, corner: Float = 120f): Float = boostDb / (1f + (freq / corner) * (freq / corner))

    /** Upper band edges at the geometric mean of neighbouring centres; the last band reaches 20 kHz. */
    fun bandEdges(): FloatArray = FloatArray(10) { i -> if (i == 9) 20000f else sqrt(FREQS[i] * FREQS[i + 1]) }

    /** EQ gains with the bass shelf folded in, limited to what the effect accepts. */
    fun combined(gains: List<Float>, bassDb: Float): FloatArray =
        FloatArray(10) { i -> (gains[i] + shelfDb(FREQS[i], bassDb)).coerceIn(-15f, 15f) }

    fun preampDb(combined: FloatArray, limiter: Boolean): Float =
        if (limiter) 0f else -0.5f * maxOf(0f, combined.max())

    fun shapeName(t: ToneConfig) = when (t.shape) {
        EqShape.V -> "V-curve"; EqShape.U -> "U-curve"; EqShape.FLAT -> "Flat"; EqShape.CUSTOM -> "Custom"
    }
}

// ---------------------------------------------------------------- profile + plan

enum class DeviceClass(val label: String) { HEADPHONES("Headphones"), SPEAKER("Speaker") }

data class Profile(val space: SpaceConfig = SpaceConfig(), val tone: ToneConfig = ToneConfig())

/** Everything an effect chain needs, computed once from a profile; null means that stage is off. */
data class EffectPlan(
    val reverb: ReverbParams?, val virt: VirtParams?,
    val eqGains: FloatArray, val eqEdges: FloatArray, val preampDb: Float, val limiter: Boolean,
    val loudnessMb: Int?,
) {
    companion object {
        fun build(p: Profile): EffectPlan {
            val amount = p.space.amount / 100f
            val rv = ReverbMath.toParams(p.space.controls, amount).takeIf { amount > 0f && p.space.controls.wet > 0f }
            val combined = EqMath.combined(p.tone.gains, EqMath.bassDb(p.tone.bass))
            return EffectPlan(
                rv, VirtMath.toParams(p.space.virtMode, p.space.virtStrength, amount),
                combined, EqMath.bandEdges(), EqMath.preampDb(combined, p.tone.limiter), p.tone.limiter,
                p.tone.loudness.takeIf { it > 0 }?.let { EqMath.loudnessMb(it) },
            )
        }
    }
}

// ---------------------------------------------------------------- persistence

object ProfileJson {
    fun controls(c: ReverbControls) = JSONObject().put("size", c.size.toDouble()).put("decay", c.decay.toDouble()).put("wet", c.wet.toDouble())
        .put("pre", c.preDelay.toDouble()).put("damp", c.damping.toDouble()).put("dens", c.density.toDouble())
    fun controls(o: JSONObject) = ReverbControls(o.optDouble("size", .5).toFloat(), o.optDouble("decay", .5).toFloat(), o.optDouble("wet", .5).toFloat(),
        o.optDouble("pre", .2).toFloat(), o.optDouble("damp", .4).toFloat(), o.optDouble("dens", .8).toFloat())

    fun toJson(p: Profile): JSONObject {
        val s = p.space; val t = p.tone
        return JSONObject()
            .put("room", s.room.name).put("controls", controls(s.controls)).put("virtMode", s.virtMode.name)
            .put("virtStrength", s.virtStrength.toDouble()).put("amount", s.amount).put("preset", s.presetId ?: JSONObject.NULL)
            .put("shape", t.shape.name).put("base", t.base.name).put("depth", t.depth).put("gains", JSONArray(t.gains.map { it.toDouble() }))
            .put("bass", t.bass).put("loudness", t.loudness).put("limiter", t.limiter)
    }

    inline fun <reified E : Enum<E>> enumOr(name: String?, d: E): E = enumValues<E>().firstOrNull { it.name == name } ?: d

    fun fromJson(o: JSONObject): Profile {
        val g = o.optJSONArray("gains")?.let { a -> List(a.length()) { a.optDouble(it).toFloat() } }?.takeIf { it.size == 10 }
        val space = SpaceConfig(
            enumOr(o.optString("room"), RoomPreset.HALL), o.optJSONObject("controls")?.let { controls(it) } ?: RoomPreset.HALL.controls,
            enumOr(o.optString("virtMode"), VirtMode.HEADPHONES), o.optDouble("virtStrength", .85).toFloat(),
            o.optInt("amount", 68).coerceIn(0, 100), if (o.isNull("preset")) null else o.optString("preset", "concert"),
        )
        val tone = ToneConfig(
            enumOr(o.optString("shape"), EqShape.V), enumOr(o.optString("base"), EqShape.V), o.optInt("depth", 60).coerceIn(0, 100),
            g ?: EqMath.shapeGains(EqShape.V, 60), o.optInt("bass", 40).coerceIn(0, 100), o.optInt("loudness", 30).coerceIn(0, 100), o.optBoolean("limiter", true),
        )
        return Profile(space, tone)
    }
}

/** Little-endian parameter blobs for the EnvironmentalReverb effect (id first, then value). */
object ReverbWire {
    private fun i32(v: Int) = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.nativeOrder()).putInt(v).array()
    private fun i16(v: Int) = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.nativeOrder()).putShort(v.toShort()).array()
    fun writes(p: ReverbParams): List<Pair<ByteArray, ByteArray>> = listOf(
        i32(0) to i16(p.roomMb), i32(1) to i16(p.roomHfMb), i32(2) to i32(p.decayMs), i32(3) to i16(p.decayHfRatio),
        i32(4) to i16(p.reflectionsMb), i32(5) to i32(p.reflectionsDelayMs), i32(6) to i16(p.reverbMb), i32(7) to i32(p.reverbDelayMs),
        i32(8) to i16(p.diffusion), i32(9) to i16(p.density),
    )
    fun loudnessWrite(mb: Int) = i32(0) to i32(mb)
}
