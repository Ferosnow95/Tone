package app.spaceeq.core

import kotlin.math.abs

/** The arithmetic of swiping between tabs. Offsets are in page widths; negative means the page has moved left. */
object Swipe {
    /** How far a page has to be pulled to stay changed when it is let go slowly. */
    const val DISTANCE = .35f
    /** Speed, in dp per second, at which a short flick is enough. */
    const val FLICK = 450f
    private const val EDGE = .12f

    /** The tab next to [tab] on [side] (+1 right, -1 left), or null at the end of the row. */
    fun neighbour(order: List<Int>, tab: Int, side: Int): Int? {
        val i = order.indexOf(tab)
        return if (i < 0) null else order.getOrNull(i + side)
    }

    /** Which side comes into view at [offset]. */
    fun side(offset: Float): Int = if (offset < 0f) 1 else -1

    /** The offset after moving by [delta]; with nothing on that side the page only gives a little. */
    fun drag(offset: Float, delta: Float, hasNeighbour: Boolean): Float {
        if (hasNeighbour) return (offset + delta).coerceIn(-1f, 1f)
        val give = (1f - abs(offset) / EDGE).coerceIn(0f, 1f)
        val back = delta * offset < 0f
        return (offset + if (back) delta else delta * give * .5f).coerceIn(-EDGE, EDGE)
    }

    /** Whether letting go at [offset] with [velocity] (dp per second) changes the tab. A flick back cancels. */
    fun commits(offset: Float, velocity: Float): Boolean = when {
        offset == 0f -> false
        abs(velocity) >= FLICK -> velocity * offset > 0f
        else -> abs(offset) >= DISTANCE
    }
}
