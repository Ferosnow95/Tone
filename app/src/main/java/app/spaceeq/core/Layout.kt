package app.spaceeq.core

/** Folded: one column with the nav pill. Wide: two panes. Compact: two panes and a side rail, for low landscape windows. */
enum class LayoutKind { FOLDED, WIDE, COMPACT }

object Layouts {
    const val WIDE_DP = 600f
    const val COMPACT_BELOW_DP = 560f

    fun of(widthDp: Float, heightDp: Float): LayoutKind = when {
        widthDp < WIDE_DP -> LayoutKind.FOLDED
        widthDp > heightDp && heightDp < COMPACT_BELOW_DP -> LayoutKind.COMPACT
        else -> LayoutKind.WIDE
    }

    /**
     * Height of the visualizer strip on the compact left pane. The graph takes what is left, so the strip
     * gives way first and grows only once the graph has about 130 dp.
     */
    fun stripHeight(paneDp: Float, fontScale: Float): Float = (paneDp - 280f - (fontScale - 1f) * 60f).coerceIn(44f, 72f)
}
