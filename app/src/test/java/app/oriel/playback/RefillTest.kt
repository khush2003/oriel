package app.oriel.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** How much a video that ran dry waits for before going on. */
class RefillTest {
    @Test fun aLoneStallGoesOnWithTheUsual() {
        val refill = Refill()
        assertEquals(3_000_000, refill.needUs(1_000))
        assertEquals("asked again of the same stall", 3_000_000, refill.needUs(1_000))
    }

    @Test fun stallsCloseTogetherWaitForMore() {
        val refill = Refill()
        refill.needUs(1_000)
        assertEquals(6_000_000, refill.needUs(31_000))
        assertEquals(10_000_000, refill.needUs(61_000))
        assertEquals(10_000_000, refill.needUs(91_000))
    }

    @Test fun aQuietSpellForgetsThem() {
        val refill = Refill()
        refill.needUs(1_000)
        refill.needUs(31_000)
        assertEquals(3_000_000, refill.needUs(31_000 + 90_000))
    }
}
