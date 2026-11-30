package io.github.ishaansingla.focusroom

import io.github.ishaansingla.focusroom.domain.EstimateSample
import io.github.ishaansingla.focusroom.domain.describeRatio
import io.github.ishaansingla.focusroom.domain.describeStats
import io.github.ishaansingla.focusroom.domain.estimateStats
import io.github.ishaansingla.focusroom.domain.suggestedEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimationTest {
    @Test fun noHistoryNoStats() = assertNull(estimateStats(emptyList()))

    @Test fun medianIgnoresOneWildSession() {
        val stats = estimateStats(
            listOf(EstimateSample(20, 30), EstimateSample(10, 15), EstimateSample(40, 60), EstimateSample(10, 100)),
        )!!
        assertEquals(1.5, stats.typicalRatio, 0.0001)
        assertEquals(4, stats.sessions)
    }

    @Test fun onlyTheLatestTenCount() {
        val newer = List(10) { EstimateSample(10, 10) }
        val older = List(5) { EstimateSample(10, 50) }
        assertEquals(1.0, estimateStats(newer + older)!!.typicalRatio, 0.0001)
    }

    @Test fun suggestionNeedsEnoughHistoryAndABias() {
        val two = estimateStats(List(2) { EstimateSample(10, 20) })
        assertNull(suggestedEstimate(30, two))
        val slow = estimateStats(List(3) { EstimateSample(10, 20) })
        assertEquals(60, suggestedEstimate(30, slow))
        val accurate = estimateStats(List(5) { EstimateSample(10, 11) })
        assertNull(suggestedEstimate(30, accurate))
    }

    @Test fun suggestionStaysInRange() {
        val slow = estimateStats(List(3) { EstimateSample(10, 100) })
        assertEquals(600, suggestedEstimate(300, slow))
    }

    @Test fun ratioWords() {
        assertEquals("Spot on", describeRatio(30, 32))
        assertEquals("Took 1.6× your guess", describeRatio(30, 48))
        assertEquals("Took 50% less than your guess", describeRatio(30, 15))
        assertEquals("No guess", describeRatio(0, 15))
    }

    @Test fun statsWords() {
        assertTrue(describeStats(estimateStats(listOf(EstimateSample(10, 20)))!!).startsWith("Finish 2 more tasks"))
        assertTrue(describeStats(estimateStats(List(3) { EstimateSample(10, 20) })!!).contains("2.0×"))
    }
}
