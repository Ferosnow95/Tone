package app.spaceeq.core

import org.json.JSONObject

/** Look-and-feel options kept in preferences: hero shape, its motion and size, the graph spectrum and theming. */
data class UiSettings(
    val motion: Int = 0,            // 0 Subtle, 1 Normal, 2 Lively
    val speed: Float = 1f,          // 0.5..1.5
    val size: Float = 1f,           // 0.6..1.0 of the space available
    val reduceMotion: Boolean = false,
    val indicator: Int = 0,         // 0 arc, 1 notch, 2 fill, 3 lobes
    val matchApp: Boolean = true,
    val theme: String = "graphite", // graphite, ocean, ember, forest, violet, mono, system
    val spectrumStyle: Int = 0,     // index into SPECTRUM_STYLES
    val spectrumOver: Boolean = false,
    val spectrumSpeed: Int = 5,     // 1..10
    val peakHold: Boolean = true,
    val hero: Int = 0,              // index into HeroShapes.NAMES
    /** Effect cards the user opened (true) or closed (false) while their effect was on. */
    val cards: Map<String, Boolean> = emptyMap(),
    /** The graph docked in the nav pill on narrow screens: full, or a slim strip. */
    val dockOpen: Boolean = true,
) {
    /** Amplitude multiplier for the shape's reaction to the music. */
    val amplitude: Float get() = if (reduceMotion) 0f else when (motion) { 0 -> .35f; 1 -> .65f; else -> 1f }

    fun toJson(): String = JSONObject().put("motion", motion).put("speed", speed.toDouble()).put("size", size.toDouble())
        .put("reduce", reduceMotion).put("indicator", indicator).put("match", matchApp).put("theme", theme)
        .put("spec", spectrumStyle).put("specOver", spectrumOver).put("specSpeed", spectrumSpeed).put("peak", peakHold).put("hero", hero).put("dock", dockOpen)
        .put("cards", JSONObject().also { o -> cards.forEach { (k, v) -> o.put(k, v) } }).toString()

    companion object {
        val SPECTRUM_STYLES = listOf("Bars", "Filled", "Line", "Off")
        const val SPECTRUM_OFF = 3
        val THEMES = listOf("graphite", "ocean", "ember", "forest", "violet", "mono", "system")
        fun fromJson(s: String?): UiSettings = runCatching {
            val o = JSONObject(s ?: return UiSettings())
            UiSettings(
                o.optInt("motion", 0).coerceIn(0, 2), o.optDouble("speed", 1.0).toFloat().coerceIn(.5f, 1.5f),
                o.optDouble("size", 1.0).toFloat().coerceIn(.6f, 1f), o.optBoolean("reduce", false),
                o.optInt("indicator", 0).coerceIn(0, 3), o.optBoolean("match", true), o.optString("theme", "graphite").takeIf { it in THEMES } ?: "graphite",
                o.optInt("spec", 0).coerceIn(0, SPECTRUM_OFF), o.optBoolean("specOver", false), o.optInt("specSpeed", 5).coerceIn(1, 10),
                o.optBoolean("peak", true), o.optInt("hero", 0).coerceIn(0, HeroShapes.NAMES.size - 1),
                o.optJSONObject("cards")?.let { c -> c.keys().asSequence().associateWith { c.optBoolean(it) } } ?: emptyMap(),
                o.optBoolean("dock", true),
            )
        }.getOrDefault(UiSettings())
    }
}

/** Attack/release smoothing used by the hero shape so it follows the music without jitter. */
object Envelope {
    fun step(cur: Float, target: Float, dt: Float, attack: Float, release: Float): Float {
        val tau = if (target > cur) attack else release
        return cur + (target - cur) * (1f - Math.exp((-dt / tau.coerceAtLeast(.001f)).toDouble()).toFloat())
    }
}
