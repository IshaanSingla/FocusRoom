package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.domain.formatCountdown
import io.github.ishaansingla.focusroom.domain.phaseAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerTest {
    private val focus = 25 * 60_000L
    private val brk = 5 * 60_000L

    @Test fun focusThenBreakThenFocus() {
        val start = 1_000_000L
        assertEquals(focus, phaseAt(start, focus, brk, start).remainingMs)
        assertTrue(phaseAt(start, focus, brk, start + focus - 1).isFocus)
        val br = phaseAt(start, focus, brk, start + focus)
        assertFalse(br.isFocus)
        assertEquals(brk, br.remainingMs)
        assertTrue(phaseAt(start, focus, brk, start + focus + brk).isFocus)
    }

    @Test fun matchesServerForMainRoom() {
        // Server: Room(cycle_start=0). 7 half-hours after the epoch is a focus start.
        val halfHour = 30 * 60_000L
        assertEquals(focus, phaseAt(0, focus, brk, 7 * halfHour).remainingMs)
    }

    @Test fun clockBeforeCycleStartStillWorks() {
        // A phone clock a few seconds behind the server must not produce negative time.
        val p = phaseAt(10_000, focus, brk, 5_000)
        assertFalse(p.isFocus)
        assertEquals(5_000, p.remainingMs)
    }

    @Test fun progressGoesZeroToOne() {
        assertEquals(0f, phaseAt(0, focus, brk, 0).progress, 0.0001f)
        assertEquals(0.5f, phaseAt(0, focus, brk, focus / 2).progress, 0.0001f)
    }

    @Test fun countdownRoundsUp() {
        assertEquals("25:00", formatCountdown(focus))
        assertEquals("0:01", formatCountdown(1))
        assertEquals("0:00", formatCountdown(0))
        assertEquals("0:00", formatCountdown(-50))
        assertEquals("4:05", formatCountdown(244_001))
    }
}
