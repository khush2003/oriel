package app.oriel.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.OrielApp
import app.oriel.TestApp
import app.oriel.core.Topic
import app.oriel.core.YouTube
import app.oriel.core.model.Chip
import app.oriel.core.model.ShelfKind
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Choosing a topic or a chip always gives a feed of its own. Invented responses from an interceptor: nothing leaves the test. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35])
class HomeComposerTest {
    private val library get() = ApplicationProvider.getApplicationContext<OrielApp>().graph.library

    private fun video(id: String) = """{"videoRenderer":{"videoId":"${id.padEnd(11, '0')}","title":{"simpleText":"Fixture $id"}}}"""

    private fun rail(title: String, ids: List<String>) =
        """{"itemSectionRenderer":{"contents":[{"shelfRenderer":{"title":{"simpleText":"$title"},"content":{"horizontalListRenderer":{"items":[${ids.joinToString(",", transform = ::video)}]}}}}]}}"""

    private fun browse(vararg rails: String) =
        """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"selected":true,"content":{"sectionListRenderer":{"contents":[${rails.joinToString(",")}]}}}}]}}}"""

    private fun found(vararg ids: String) =
        """{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[${ids.joinToString(",", transform = ::video)}]}}]}}}}}"""

    private fun composer(reply: (path: String) -> String): HomeComposer {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply(chain.request().url.encodedPath).toResponseBody("application/json".toMediaType())).build()
        }.build()
        return HomeComposer(YouTube(client), library)
    }

    @Test fun aTopicIsOneFeedTakenInTurnFromItsRails() = runBlocking {
        val home = composer { browse(rail("New", List(8) { "a$it" }), rail("Popular", List(8) { "b$it" })) }
        val feed = home.topic(Topic.MUSIC)
        assertTrue("no rails", feed.shelves.none { it.kind == ShelfKind.CAROUSEL })
        assertEquals(listOf("a0", "b0", "a1", "b1"), feed.items.take(4).map { it.id.trimEnd('0').padEnd(2, '0') })
        assertEquals(16, feed.items.size)
        assertNotNull("and it goes on", feed.continuation)
    }

    @Test fun aBareTopicIsFilledOutBySearching() = runBlocking {
        val home = composer { path -> if (path.endsWith("search")) found("s1", "s2") else browse() }
        assertEquals(2, home.topic(Topic.GAMING).items.size)
    }

    @Test fun aChipWithNoPageIsSearchedFor() = runBlocking {
        val home = composer { path -> if (path.endsWith("search")) found("s1") else "{}" }
        assertEquals(1, home.filter(Chip("Jazz", "stale-token")).items.size)
        assertEquals(1, home.filter(Chip("Jazz", null)).items.size)
    }
}
