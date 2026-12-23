package app.atelier.canvas

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MemoryBudgetTest {

    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun `richtet sich nach dem Geraet, in Grenzen`() {
        val budget = MemoryBudget()
        assertTrue(budget.gpuBytes(4 * gb) in 480 * mb..500 * mb)
        assertEquals(192 * mb, budget.gpuBytes(gb))
        assertEquals(1536 * mb, budget.gpuBytes(24 * gb))
        assertEquals(96 * mb, budget.storeBytes(gb))
        assertEquals(512 * mb, budget.storeBytes(24 * gb))
    }

    @Test
    fun `sinkt nach Speichermangel bis zur Untergrenze`() {
        var budget = MemoryBudget()
        val full = budget.gpuBytes(4 * gb)
        budget = budget.afterShortage()
        assertTrue(budget.gpuBytes(4 * gb) < full)
        repeat(20) { budget = budget.afterShortage() }
        assertEquals(MemoryBudget.MIN_FACTOR, budget.factor)
    }

    @Test
    fun `steigt erst nach mehreren sauberen Sitzungen`() {
        val low = MemoryBudget().afterShortage()
        var budget = low
        repeat(MemoryBudget.SESSIONS_TO_GROW - 1) { budget = budget.afterCleanSession() }
        assertEquals(low.factor, budget.factor)
        // Ein Rückschlag dazwischen beginnt die Zählung neu.
        assertEquals(0, budget.afterShortage().cleanSessions)
        budget = budget.afterCleanSession()
        assertTrue(budget.factor > low.factor)
        repeat(100) { budget = budget.afterCleanSession() }
        assertEquals(1f, budget.factor)
    }
}
