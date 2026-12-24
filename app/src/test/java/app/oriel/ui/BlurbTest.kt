package app.oriel.ui

import app.oriel.ui.player.BlurbLink
import app.oriel.ui.player.blurb
import app.oriel.ui.player.moments
import app.oriel.ui.player.shortAge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlurbTest {
    private val text = """
        We built a cabin over one winter.

        0:00 The plan
        4:20 The roof

        The drawings: https://example.com/drawings
        https://www.example.com/tools/
        Read https://example.com/essay before you start, it is the longest and the most useful thing on this list.
        Music by a friend.
    """.trimIndent()

    @Test fun takesTheAuthorsLinksOut() {
        val b = blurb(text, chapters = true)
        assertEquals("We built a cabin over one winter.", b.body)
        assertEquals(listOf(BlurbLink("The drawings", "https://example.com/drawings"), BlurbLink("example.com/tools", "https://www.example.com/tools/")), b.links)
        assertEquals("Read https://example.com/essay before you start, it is the longest and the most useful thing on this list.\nMusic by a friend.", b.smallPrint)
    }

    @Test fun keepsChapterLinesThePageHasNoPicturesFor() =
        assertEquals("We built a cabin over one winter.\n\n0:00 The plan\n4:20 The roof", blurb(text, chapters = false).body)

    @Test fun wordsAfterTheLinksAreTheBodyWhenThereAreNoneBefore() =
        assertEquals("Hello there.", blurb("Shop: https://example.com\nHello there.", chapters = false).body)

    @Test fun readsAges() {
        assertEquals("2h", shortAge("2 hours ago"))
        assertEquals("11mo", shortAge("Streamed 11 months ago"))
        assertNull(shortAge("12 Dec 2026"))
    }

    @Test fun findsTheMomentsACommentNames() = assertEquals(listOf(260_000L, 3_723_000L), moments("4:20 and 1:02:03, not https://example.com/4:30"))
}
