package app.spaceeq

import app.spaceeq.core.Nav
import app.spaceeq.core.Swipe
import org.junit.Assert.*
import org.junit.Test

class SwipeTest {
    @Test fun neighboursFollowTheOrderShown() {
        val o = Nav.order(false)
        assertEquals(Nav.TONE, Swipe.neighbour(o, Nav.HOME, 1))
        assertNull(Swipe.neighbour(o, Nav.HOME, -1))
        assertNull(Swipe.neighbour(o, Nav.DYNAMICS, 1))
        assertNull(Swipe.neighbour(Nav.order(true), Nav.TONE, -1))
    }
    @Test fun flickOrDistanceCommits() {
        assertTrue(Swipe.commits(-.4f, 0f)); assertFalse(Swipe.commits(-.2f, 0f))
        assertTrue(Swipe.commits(-.05f, -900f)); assertFalse(Swipe.commits(-.6f, 900f))
        assertFalse(Swipe.commits(0f, 900f))
    }
    @Test fun theEndsOnlyGive() {
        var x = 0f
        repeat(100) { x = Swipe.drag(x, .05f, false) }
        assertTrue("$x", x in .05f..(.12f))
        assertTrue(Swipe.drag(x, -.05f, false) < x)
        assertEquals(-1f, Swipe.drag(-.9f, -.5f, true))
    }
}
