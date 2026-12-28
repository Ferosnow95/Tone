package app.spaceeq.core

/** Which tabs a layout shows. Ids are fixed: they are saved state, and 3 (Pipeline) still arrives from the fix notification. */
object Nav {
    const val HOME = 0
    const val SPACE = 1
    const val TONE = 2
    const val PIPELINE = 3
    const val DYNAMICS = 4

    /** In the order shown. Wide layouts keep the graph on screen, so they need no Home. */
    fun order(wide: Boolean): List<Int> = if (wide) listOf(TONE, SPACE, DYNAMICS) else listOf(HOME, TONE, SPACE, DYNAMICS)

    /** The tab to show for the chosen one; the choice itself is kept, so a Home selection returns when the window narrows. */
    fun shown(tab: Int, wide: Boolean): Int = if (tab in order(wide)) tab else order(wide).first()
}
