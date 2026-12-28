package app.oriel.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How much a video that ran dry waits for before going on. */
class RefillTest {
    @Test fun repeatedStallsIncreaseTheWaitUntilAQuietSpell() {
        val refill = Refill()
        val initial = refill.needUs(1_000)
        assertEquals("same stall", initial, refill.needUs(1_000))
        val second = refill.needUs(31_000)
        val third = refill.needUs(61_000)
        assertTrue(initial > 0 && second > initial && third > second)
        assertEquals("capped", third, refill.needUs(91_000))
        assertEquals("reset", initial, refill.needUs(181_000))
    }
}
