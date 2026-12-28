package app.spaceeq.capture

/** How far the media volume is below full, as RootlessJamesDSP/TarnDSP derive it (GPL-3.0). */
object VolumeMath {
    /** Attenuation in positive dB for (dynamic loudness, level estimate). [streamDb] may be NaN when unknown. */
    fun attenuation(index: Int, max: Int, streamDb: Float): Pair<Double, Double> = when {
        index <= 0 || (streamDb.isInfinite() && streamDb < 0) -> 0.0 to 90.0
        index >= max -> 0.0 to 0.0
        streamDb.isFinite() && streamDb <= 0f -> (-streamDb).toDouble().let { it.coerceIn(0.0, 45.0) to it.coerceIn(0.0, 90.0) }
        else -> ((1.0 - index.toDouble() / max.coerceAtLeast(1)) * 40.0).let { it.coerceIn(0.0, 45.0) to it.coerceIn(0.0, 90.0) }
    }
}
