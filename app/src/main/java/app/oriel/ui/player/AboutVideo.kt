package app.oriel.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.oriel.core.model.Video
import app.oriel.core.model.WatchPage
import app.oriel.ui.AppState
import app.oriel.ui.components.OrielIcons
import app.oriel.ui.components.PAGE_GUTTER
import app.oriel.ui.components.SHEET_GUTTER
import app.oriel.ui.components.SkeletonLine
import app.oriel.ui.components.quietInk
import app.oriel.ui.components.rowLine
import app.oriel.ui.components.veil
import app.oriel.ui.theme.ArtworkPalette
import app.oriel.ui.theme.CardPress
import app.oriel.ui.theme.TilePress


private val LINE_BREAKS = Regex("\\s*\n\\s*")

/**
 * What the video is about, set on the page itself: the start of what its author says, and what
 * else there is to find. A tap opens the whole of it ([AboutPanel]).
 */
@Composable
internal fun AboutLines(page: WatchPage?, palette: ArtworkPalette, modifier: Modifier, onClick: () -> Unit) {
    val parts = remember(page?.description, page?.chapters?.isEmpty()) { page?.blurb() }
    Column(
        Modifier.fillMaxWidth().then(modifier).clickable(null, CardPress, enabled = page != null, onClickLabel = "Open the description", onClick = onClick)
            .padding(horizontal = PAGE_GUTTER, vertical = 8.dp),
    ) {
        when {
            page == null -> {
                SkeletonLine(0.95f, height = 11.dp)
                SkeletonLine(0.6f, height = 11.dp, modifier = Modifier.padding(top = 8.dp))
            }
            !parts?.body.isNullOrEmpty() -> Text(
                parts.body.replace(LINE_BREAKS, "  "), style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp), color = palette.onBackground.copy(alpha = 0.9f),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                contents(page, parts), style = MaterialTheme.typography.labelLarge, color = palette.onBackground.copy(alpha = QUIET),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Icon(OrielIcons.Chevron, null, tint = palette.onBackground.copy(alpha = QUIET), modifier = Modifier.padding(start = 6.dp).size(11.dp))
        }
    }
}

private fun WatchPage.blurb(): Blurb = blurb(description.orEmpty(), chapters = chapters.isNotEmpty())

private fun contents(page: WatchPage?, parts: Blurb?): String {
    val chapters = page?.chapters?.size ?: 0
    val links = parts?.links?.size ?: 0
    return listOfNotNull(
        "About",
        if (chapters > 0) (if (chapters == 1) "1 chapter" else "$chapters chapters") else null,
        if (links > 0) (if (links == 1) "1 link" else "$links links") else null,
    ).joinToString("  ·  ")
}

/** The whole description: its figures, what the author says, the chapters, their links, and whatever they put after those. */
@Composable
internal fun AboutPanel(app: AppState, video: Video, page: WatchPage, list: LazyListState) {
    val parts = remember(page.description, page.chapters.isEmpty()) { page.blurb() }
    val taps = remember(app) { TextTaps(onTime = { app.connection.seekTo(it) }, onLink = { if (!app.openLink(it)) app.openExternally(it) }) }
    val chapters = remember(page.chapters) { page.chapters.distinctBy { it.startMs } }
    val position = rememberPosition(app.connection, 500)
    val playing by remember(chapters) { derivedStateOf { chapters.indexOfLast { it.startMs <= position.longValue } } }
    val reading = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
    val gutter = Modifier.padding(horizontal = SHEET_GUTTER)
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp)) {
        item(key = "title") { Text(video.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = gutter) }
        item(key = "figures") { Figures(video, page) }
        if (parts.body.isNotEmpty()) item(key = "body") { LinkedText(parts.body, taps, gutter.padding(top = 4.dp, bottom = 8.dp), style = reading) }
        if (chapters.isNotEmpty()) {
            item(key = "chapters") { AboutHeading("Chapters") }
            itemsIndexed(chapters, key = { _, ch -> "ch${ch.startMs}" }, contentType = { _, _ -> "chapter" }) { i, ch ->
                ChapterRow(ch, video.id, playing = i == playing) { app.connection.seekTo(ch.startMs) }
            }
        }
        if (parts.links.isNotEmpty()) {
            item(key = "links") { AboutHeading("Links") }
            itemsIndexed(parts.links, key = { _, l -> "l${l.url}" }, contentType = { _, _ -> "link" }) { i, link -> LinkRow(link, first = i == 0) { taps.onLink(link.url) } }
        }
        if (parts.smallPrint.isNotEmpty()) item(key = "rest") {
            AboutHeading("Also")
            LinkedText(parts.smallPrint, taps, gutter, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp))
        }
        if (page.description.isNullOrBlank()) item(key = "none") { Text("No description.", style = MaterialTheme.typography.bodyLarge, color = quietInk(), modifier = gutter.padding(top = 4.dp)) }
    }
}

@Composable
private fun AboutHeading(text: String) = Text(
    text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.padding(horizontal = SHEET_GUTTER).padding(top = 22.dp, bottom = 8.dp).semantics { heading() },
)

/** The numbers side by side, then the exact ones under them. */
@Composable
private fun Figures(video: Video, page: WatchPage) {
    val figures = buildList {
        (page.viewCountShort ?: video.viewsText)?.let { add(it.substringBefore(' ') to if (video.isLive) "watching" else "views") }
        page.likeCount?.let { add(it to "likes") }
        shortAge(page.relativeDate)?.let { add(it to "ago") }
    }
    val exact = listOfNotNull(page.viewCount, page.date).joinToString("  ·  ")
    Column(Modifier.padding(horizontal = SHEET_GUTTER, vertical = 14.dp)) {
        if (figures.isNotEmpty()) Row(Modifier.fillMaxWidth().background(veil(), RoundedCornerShape(18.dp)).padding(vertical = 13.dp)) {
            figures.forEach { (value, label) ->
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    Text(label, style = MaterialTheme.typography.labelMedium, color = quietInk())
                }
            }
        }
        if (exact.isNotEmpty()) Text(exact, style = MaterialTheme.typography.labelMedium, color = quietInk(), modifier = Modifier.padding(top = 10.dp))
    }
}

/** A link by the name its author gave it, over where it goes. */
@Composable
private fun LinkRow(link: BlurbLink, first: Boolean, onClick: () -> Unit) {
    val site = remember(link.url) { link.url.substringAfter("://").removePrefix("www.").substringBefore('/') }
    Row(
        Modifier.rowLine(!first, SHEET_GUTTER).fillMaxWidth().clickable(null, TilePress, role = Role.Button, onClick = onClick)
            .heightIn(min = 54.dp).padding(horizontal = SHEET_GUTTER, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(link.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!link.label.contains(site, ignoreCase = true)) Text(site, style = MaterialTheme.typography.labelMedium, color = quietInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(OrielIcons.OpenExternal, null, tint = quietInk(), modifier = Modifier.padding(start = 12.dp).size(16.dp))
    }
}
