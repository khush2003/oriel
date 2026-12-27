package app.oriel.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningTest {
    private val opening = Opening()

    @Test fun noAddedWaitWhenTheLineKeepsUpAtSpeed() {
        assertFalse(opening.ready("one", 0, 100_000, 4f, false))
        assertTrue(opening.ready("one", 500, 2_500_000, 4f, true))
    }

    @Test fun anOpeningOnlyJustAheadOfPlaybackCanFinishTheFirstSegment() {
        assertFalse(opening.ready("one", 0, 100_000, 1f, false))
        assertFalse(opening.ready("one", 900, 1_600_000, 1f, true))
        assertFalse(opening.ready("one", 2_700, 4_600_000, 1f, true))
        assertTrue(opening.ready("one", 3_000, 5_000_000, 1f, true))
    }

    @Test fun playbackCanStartSoonerWhenTheFirstSegmentIsShortAtSpeed() {
        assertFalse(opening.ready("one", 0, 100_000, 2f, false))
        assertTrue(opening.ready("one", 1_200, 3_000_000, 2f, true))
    }

    @Test fun aSteadyLeadCanStartBeforeTheEndOfTheFirstSegment() {
        assertFalse(opening.ready("one", 0, 100_000, 1f, false))
        assertFalse(opening.ready("one", 1_300, 1_600_000, 1f, true))
        assertFalse(opening.ready("one", 2_500, 3_000_000, 1f, true))
        assertTrue(opening.ready("one", 3_050, 3_600_000, 1f, true))
    }

    @Test fun anOpeningBurstCannotHideASlowdown() {
        assertFalse(opening.ready("one", 0, 100_000, 1f, false))
        assertFalse(opening.ready("one", 900, 1_600_000, 1f, true))
        assertFalse(opening.ready("one", 2_500, 4_400_000, 1f, true))
        assertFalse(opening.ready("one", 3_050, 4_500_000, 1f, true))
    }

    @Test fun aSlowOpeningGetsABoundedWaitForAnotherFile() {
        assertFalse(opening.ready("one", 0, 100_000, 2f, false))
        assertFalse(opening.ready("one", 2_000, 3_000_000, 2f, true))
        assertTrue(opening.ready("one", 4_000, 3_500_000, 2f, true))
    }

    @Test fun theWaitEndsAsSoonAsDeliveryCatchesUpOrTheItemChanges() {
        assertFalse(opening.ready("one", 0, 100_000, 2f, false))
        assertFalse(opening.ready("one", 2_000, 3_000_000, 2f, true))
        assertTrue(opening.ready("one", 2_500, 5_500_000, 2f, true))
        assertTrue(opening.ready("two", 10_000, 5_500_000, 2f, true))
    }
}
