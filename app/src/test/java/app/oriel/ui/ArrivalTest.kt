package app.oriel.ui

import app.oriel.ui.components.Arrival
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalTest {
    @Test fun `rows that follow placeholders take turns`() {
        val arrival = Arrival()
        arrival.awaited = true
        assertEquals(listOf(0, 1, 2), List(3) { arrival.turn() })
    }

    @Test fun `rows scrolled to get none`() {
        assertEquals(-1, Arrival().turn())
    }

    @Test fun `only a screenful rises`() {
        val arrival = Arrival()
        arrival.awaited = true
        assertEquals(-1, List(9) { arrival.turn() }.last())
    }

    @Test fun `a second load arrives again`() {
        val arrival = Arrival()
        arrival.awaited = true
        repeat(4) { arrival.turn() }
        arrival.awaited = true
        assertEquals(0, arrival.turn())
    }
}
