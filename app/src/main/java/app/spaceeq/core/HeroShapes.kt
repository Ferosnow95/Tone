package app.spaceeq.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** The hero outlines as a radius (1 = nominal) by angle. */
object HeroShapes {
    val NAMES = listOf("Cookie", "Pebble", "Clover", "Burst", "Ripple")
    const val RIPPLE = 4

    /** 0 would be a plain cosine, 1 sharp points. */
    private const val BURST_ROUND = .55f

    /** [q] is the angle plus the slow rotation, [t] seconds of motion, [e] the energy of the music, 0 when still. */
    fun radius(shape: Int, q: Float, t: Float, e: Float): Float = when (shape) {
        0 -> 1f + (.05f + .05f * e) * cos(9f * q)
        1 -> 1f + .07f * sin(2f * q + t * .4f) + .05f * sin(3f * q - t * .3f) + .04f * e
        2 -> .96f + (.13f + .04f * e) * cos(4f * q)
        // sixteen points: a triangle wave with its tips and valleys rounded off alike
        3 -> .97f + (.07f + .07f * e) * asin(-BURST_ROUND * cos(16f * q)) / asin(BURST_ROUND)
        else -> 1f + .02f * e
    }
}
