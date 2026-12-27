package app.spaceeq.core

import kotlin.math.pow
import kotlin.math.roundToInt

/** The visualizer: mirrored bars from the spectrum bands, doubling as the Space amount control. */
object VizMath {
    const val BARS = 36
    const val KEY_STEP = 2

    /** Space amount for a touch at [x] on a canvas [width] wide: the position itself, not a relative move. */
    fun amountAt(x: Float, width: Float): Int = if (width <= 0f) 0 else ((x / width).coerceIn(0f, 1f) * 100).roundToInt()

    fun step(amount: Int, steps: Int): Int = (amount + steps * KEY_STEP).coerceIn(0, 100)

    fun band(bar: Int, bars: Int, bands: Int): Int = bar * bands / bars

    /** Bar height for a band level of 0..1; a low flat stub when off or silent. */
    fun barHeight(level: Float, on: Boolean, height: Float, min: Float): Float =
        maxOf(min, (if (on) minOf(1f, level * 1.12f).coerceAtLeast(0f).pow(1.25f) else .03f) * height)

    /** Bright up to the amount, dim after it, with the bar under the edge in between. */
    fun barAlpha(bar: Int, bars: Int, amount: Int): Float = .2f + .8f * (amount / 100f * bars - bar).coerceIn(0f, 1f)
}
