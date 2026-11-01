package app.atelier.debug

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LatencyBudgetTest {

    @Test
    fun `Grenzen aus Spec 10 gehoeren zur besseren Klasse`() {
        assertEquals(LatencyRating.WithinHighEnd, LatencyBudget.rate(0.0))
        assertEquals(LatencyRating.WithinHighEnd, LatencyBudget.rate(25.0))
        assertEquals(LatencyRating.WithinMidRange, LatencyBudget.rate(25.1))
        assertEquals(LatencyRating.WithinMidRange, LatencyBudget.rate(40.0))
        assertEquals(LatencyRating.OverBudget, LatencyBudget.rate(40.1))
    }
}
