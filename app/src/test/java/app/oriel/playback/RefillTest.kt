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

    @Test fun videoArrivingFasterThanItPlaysGoesOnAtOnce() {
        val refill = Refill()
        refill.needUs(1_000)
        // A third stall in a row asks for ten seconds, until a second shows four arriving.
        assertEquals(6_000_000, refill.needUs(31_000))
        assertEquals(10_000_000, refill.needUs(61_000, nowMs = 61_000, bufferedUs = 0))
        assertEquals(1_500_000, refill.needUs(61_000, nowMs = 62_000, bufferedUs = 4_000_000))
    }

    @Test fun atDoubleSpeedItTakesTwiceTheVideoToCountAsFast() {
        val refill = Refill()
        refill.needUs(1_000, nowMs = 1_000, bufferedUs = 0, speed = 2f)
        assertEquals(3_000_000, refill.needUs(1_000, nowMs = 2_000, bufferedUs = 3_000_000, speed = 2f))
        assertEquals(1_500_000, refill.needUs(1_000, nowMs = 3_000, bufferedUs = 8_000_000, speed = 2f))
    }

    @Test fun aTrickleStillWaits() {
        val refill = Refill()
        refill.needUs(1_000, nowMs = 1_000, bufferedUs = 0)
        assertEquals(3_000_000, refill.needUs(1_000, nowMs = 5_000, bufferedUs = 400_000))
    }

    @Test fun aQuietSpellForgetsThem() {
        val refill = Refill()
        refill.needUs(1_000)
        refill.needUs(31_000)
        assertEquals(3_000_000, refill.needUs(31_000 + 90_000))
    }
}
