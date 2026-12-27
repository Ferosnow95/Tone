package app.spaceeq

import app.spaceeq.capture.CaptureRules
import app.spaceeq.capture.CaptureRules.Verdict
import app.spaceeq.core.ChainPolicy
import app.spaceeq.core.IdleChain
import app.spaceeq.core.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Patch0301Test {
    private fun idle(session: Int, pkg: String, since: Long) = IdleChain(session, pkg, since)

    @Test fun limitsAreNotTouchedWhenTheyHold() {
        assertEquals(emptyList<Int>(), ChainPolicy.evictions(emptyList()))
        assertEquals(emptyList<Int>(), ChainPolicy.evictions(listOf(idle(1, "a", 10), idle(2, "b", 20))))
    }

    @Test fun onePerPackageKeepsTheNewest() {
        assertEquals(listOf(1, 2), ChainPolicy.evictions(listOf(idle(2, "a", 20), idle(3, "a", 30), idle(1, "a", 10))))
    }

    @Test fun twoOverallReleasesTheOldestFirst() {
        assertEquals(listOf(1, 2), ChainPolicy.evictions(listOf(idle(1, "a", 10), idle(2, "b", 20), idle(3, "c", 30), idle(4, "d", 40))))
    }

    @Test fun bothLimitsTogether() {
        // the older "b" chain goes for its package, "a" goes for the overall limit
        assertEquals(listOf(1, 2), ChainPolicy.evictions(listOf(idle(1, "a", 10), idle(2, "b", 20), idle(3, "b", 30), idle(4, "c", 40))))
    }

    private fun run(now: Long, block: Long = now, signal: Long = now, active: List<Long> = emptyList(), lastPlayed: Long? = null, seen: Long = now) =
        CaptureRules.verdict(CaptureRules.Run(now, 1_000, block, signal, seen, active, lastPlayed))

    @Test fun shortPauseKeepsCapture() {
        assertEquals(Verdict.KEEP, run(now = 40_000, signal = 10_000, lastPlayed = 10_000))
        assertEquals(Verdict.IDLE, run(now = 55_000, signal = 10_000, lastPlayed = 10_000))
    }

    @Test fun pausedPlayerIsNeitherStalledNorSilent() {
        assertEquals(Verdict.KEEP, run(now = 30_000, block = 10_000, signal = 10_000, lastPlayed = 10_000))
    }

    @Test fun resumeAfterALongPauseGetsTimeToDeliver() {
        assertEquals(Verdict.KEEP, run(now = 30_500, block = 10_000, signal = 10_000, active = listOf(30_000), lastPlayed = 30_500))
    }

    @Test fun staleReadingDoesNotCondemn() {
        // the pipe went quiet and the only reading saying "playing" is from before the limit
        assertEquals(Verdict.KEEP, run(now = 20_000, block = 15_000, signal = 15_000, active = listOf(5_000), lastPlayed = 20_000, seen = 16_000))
    }

    @Test fun stallAndSilenceWhilePlaying() {
        assertEquals(Verdict.STALL, run(now = 20_000, block = 15_000, signal = 15_000, active = listOf(5_000), lastPlayed = 20_000))
        assertEquals(Verdict.SILENT, run(now = 9_000, signal = 1_000, active = listOf(1_200), lastPlayed = 9_000))
        assertEquals(Verdict.SILENT, run(now = 40_000, signal = 10_000, active = listOf(30_000), lastPlayed = 40_000))
    }

    @Test fun audioHeardJustBeforeTheReadingCounts() {
        assertEquals(Verdict.KEEP, run(now = 40_000, signal = 29_500, active = listOf(30_000), lastPlayed = 40_000))
    }

    @Test fun closedSessionNeedsAFreshReading() {
        assertTrue(CaptureRules.stillPlaying(null, 100))
        assertFalse(CaptureRules.stillPlaying(1_000, 900))
        assertFalse(CaptureRules.stillPlaying(1_000, 1_300))
        assertTrue(CaptureRules.stillPlaying(1_000, 1_500))
    }

    @Test fun logShowsTheLastTwoNameSegments() {
        assertTrue(LogEntry(0, 1, "com.x.beta", "skip", "r").line().contains("x.beta"))
    }
}
