package app.oriel.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a home made on the device goes on past its first page. */
class HomeSeedsTest {
    @Test fun aTokenReadsBackAsItWasWritten() {
        val seeds = HomeSeeds.read(HomeSeeds(listOf("a", "b", "c", "d"), listOf("x")).token!!)
        assertEquals(listOf("a", "b", "c"), seeds.now)
        assertEquals("composed:a,b,c,d;x", seeds.token)
    }

    @Test fun aPagesVideosSeedTheNextOnes() {
        val next = HomeSeeds(listOf("a", "b", "c", "d"), emptyList()).after(listOf("p", "q", "r", "s", "t", "u"))
        assertEquals(listOf("d", "p", "u"), next.now)
    }

    @Test fun itNeverSeedsFromTheSameVideoTwice() {
        val next = HomeSeeds(listOf("a", "b", "c"), listOf("old")).after(listOf("a", "1", "2", "3", "4", "old"))
        assertNull("nothing new to go on from", next.token)
    }

    @Test fun itStaysShort() {
        var seeds = HomeSeeds(listOf("s"), emptyList())
        repeat(100) { page -> seeds = seeds.after(List(60) { "v$page-$it" }) }
        assertTrue(seeds.token!!.length < 1_000)
    }
}
