package app.spaceeq.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The hero outlines as a radius (1 = nominal) by angle. */
object HeroShapes {
    val NAMES = listOf("Cookie", "Pebble", "Clover", "Burst", "Ripple")
    const val RIPPLE = 4

    /** [q] is the angle plus the slow rotation, [t] seconds of motion, [e] the energy of the music, 0 when still. */
    fun radius(shape: Int, q: Float, t: Float, e: Float): Float = when (shape) {
        0 -> 1f + (.05f + .05f * e) * cos(9f * q)
        1 -> 1f + .07f * sin(2f * q + t * .4f) + .05f * sin(3f * q - t * .3f) + .04f * e
        2 -> .96f + (.13f + .04f * e) * cos(4f * q)
        3 -> {
            val turn = q * 16f / (2f * PI.toFloat())
            val saw = ((turn % 1f) + 1f) % 1f
            .97f + (.07f + .07f * e) * (1f - abs(saw * 2f - 1f) * 2f)
        }
        else -> 1f + .02f * e
    }
}
