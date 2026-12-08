package com.aethertube.app.bitchord

/*
 * Ported from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0.
 * Source: sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/screens/HomeScreen.kt
 * and TopPicksShelf.kt, adapted for AetherTube: Compose Android (not KMP),
 * Coil 2, Material icons in place of BitChord's drawables, AetherTube I18n.
 */

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aethertube.app.I18n
import com.aethertube.app.R

/** The page gutter the feed rows run to. */
val PAGE_GUTTER = 16.dp

/** Width of one shelf card, as BitChord lays them: 166dp. */
val SHELF_CARD_WIDTH = 166.dp

/** Track rows of Recents sit four to a column. */
const val RECENT_TRACKS_PER_COLUMN = 4

/**
 * The home feed's rows, rendered BitChord's way: a Top Picks row above,
 * Recents as a four-per-column pager, everything else as shelf cards, and
 * music videos as widescreen cards.
 */
@Composable
fun BitchordHomeTitle(name: String?) {
    Column(Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, bottom = 10.dp)) {
        Text(
            text = name ?: I18n.t("listen_now", "Listen now"),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

/** BitChord's section header: title, and the strapline under it when there is one. */
@Composable
internal fun BitchordSectionHeader(title: String, subtitle: String = "", onShowAll: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .padding(horizontal = PAGE_GUTTER, vertical = 10.dp)
            .fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** BitChord's shelf-row wrapper: one horizontal scroller with shared padding. */
@Composable
fun BitchordShelfRow(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: LazyListScope.() -> Unit,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = horizontalArrangement,
        content = content,
    )
}

/**
 * One row of Recents' four-to-a-column pager: title, subtitle, art at the
 * row size, and a small playing mark on the row that is playing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BitchordCompactTrackRow(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    isVideo: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp)) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(if (isVideo) RoundedCornerShape(7.dp) else RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            if (isCurrent && isPlaying) BitchordPlayingBars(Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** BitChord's playing mark: three bars breathing out of step. */
@Composable
internal fun BitchordPlayingBars(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val transition = rememberInfiniteTransition(label = "playingBars")
    val phases = remember { listOf(0, 40, 80) }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        phases.forEach { delay ->
            val scale by transition.animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 500, delayMillis = -delay, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar",
            )
            Box(
                Modifier
                    .size(width = 3.dp, height = 14.dp * scale)
                    .background(color, RoundedCornerShape(2.dp)),
            )
        }
    }
}

/** A music video, as the web player lays one out: thumbnail at 16:9, credit under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BitchordVideoShelfCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier.width(248.dp),
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    Column(
        modifier = modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (isCurrent && isPlaying) BitchordPlayingBars(Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A square shelf card: cover at 166dp, title and credit under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BitchordShelfCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier.width(SHELF_CARD_WIDTH),
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    Column(
        modifier = modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (isCurrent && isPlaying) BitchordPlayingBars(Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** BitChord's Recents shelf: one header, then rows four to a column. */
@Composable
internal fun BitchordRecentShelf(
    shelf: HomeShelf,
    playingId: String?,
    isPlaying: Boolean,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        BitchordSectionHeader(
            title = localizeShelfTitle(shelf.title),
            subtitle = shelf.subtitle,
        )
        BoxWithConstraints {
            val columnWidth = maxWidth / 2.2f
            BitchordShelfRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(shelf.items.chunked(RECENT_TRACKS_PER_COLUMN)) { column ->
                    Column(Modifier.width(columnWidth)) {
                        column.forEach { item ->
                            BitchordCompactTrackRow(
                                title = item.title,
                                subtitle = item.subtitle,
                                thumbnailUrl = item.thumbnailUrl,
                                onClick = { onItemClick(item) },
                                onLongPress = onItemLongPress?.let { { it(item) } },
                                isCurrent = playingId != null && item.videoId == playingId,
                                isPlaying = playingId != null && item.videoId == playingId && isPlaying,
                                isVideo = item.isVideo,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** BitChord's cards shelf: header, then square cards scrolling off the page. */
@Composable
internal fun BitchordShelf(
    shelf: HomeShelf,
    playingId: String?,
    isPlaying: Boolean,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        BitchordSectionHeader(title = localizeShelfTitle(shelf.title), subtitle = shelf.subtitle)
        BitchordShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(shelf.items) { item ->
                if (shelf.layout == ShelfLayout.VIDEO) {
                    BitchordVideoShelfCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongPress = onItemLongPress?.let { { it(item) } },
                        isCurrent = playingId != null && item.videoId == playingId,
                        isPlaying = playingId != null && item.videoId == playingId && isPlaying,
                    )
                } else {
                    BitchordShelfCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongPress = onItemLongPress?.let { { it(item) } },
                        isCurrent = playingId != null && item.videoId == playingId,
                        isPlaying = playingId != null && item.videoId == playingId && isPlaying,
                    )
                }
            }
        }
    }
}

/** The shelves laid into a feed column, BitChord's order and treatments. */
internal fun LazyListScope.bitchordShelves(
    shelves: List<HomeShelf>,
    playingId: String?,
    isPlaying: Boolean,
    onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    topPicks: List<TopPick>?,
    onTopPickClick: ((TopPick, String) -> Unit)?,
) {
    if (onTopPickClick != null && !topPicks.isNullOrEmpty()) {
        item(key = "top-picks") {
            BitchordTopPicksShelf(picks = topPicks, onClick = onTopPickClick)
        }
    }
    shelves.forEachIndexed { index, shelf ->
        item(key = shelf.title + index) {
            val openItem: (ShelfItem) -> Unit = { item -> onItemClick(item, shelf.title) }
            if (shelf.layout == ShelfLayout.LIST) {
                BitchordRecentShelf(
                    shelf = shelf,
                    playingId = playingId,
                    isPlaying = isPlaying,
                    onItemClick = openItem,
                    onItemLongPress = onItemLongPress,
                )
            } else {
                BitchordShelf(
                    shelf = shelf,
                    playingId = playingId,
                    isPlaying = isPlaying,
                    onItemClick = openItem,
                    onItemLongPress = onItemLongPress,
                )
            }
        }
    }
}

/** YouTube's shelf headings, in the listener's language where we carry one. */
internal fun localizeShelfTitle(title: String): String = when (title.trim().lowercase()) {
    "listen again" -> I18n.t("shelf_listen_again", "Listen again")
    "quick picks" -> I18n.t("shelf_quick_picks", "Quick picks")
    "mixed for you" -> I18n.t("shelf_mixed_for_you", "Mixed for you")
    "new releases" -> I18n.t("shelf_new_releases", "New releases")
    "top picks" -> I18n.t("shelf_top_picks", "Top picks")
    "recommended" -> I18n.t("shelf_recommended", "Recommended")
    else -> title
}

/**
 * BitChord's Top Picks row, the card structure of TopPicksShelf.kt. The row
 * renders only when picks exist; the queue behind a station card is fetched
 * on tap, never ahead of time.
 */
@Composable
internal fun BitchordTopPicksShelf(
    picks: List<TopPick>,
    onClick: (TopPick, String) -> Unit,
) {
    Column(Modifier.padding(bottom = 26.dp)) {
        BitchordSectionHeader(I18n.t("shelf_top_picks_for_you", "Top Picks for You"))
        BitchordShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(picks) { pick ->
                BitchordTopPickCard(pick = pick, onClick = { onClick(pick, I18n.t("shelf_top_picks", "Top picks")) })
            }
        }
    }
}

/** One Top Picks card, BitChord's shape: eyebrow line, art, title, credit. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BitchordTopPickCard(
    pick: TopPick,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.width(SHELF_CARD_WIDTH),
) {
    val eyebrow = when (pick.kind) {
        TopPickKind.LATEST_RELEASE -> I18n.t("pick_new", "NEW RELEASE")
        TopPickKind.PERSONAL_STATION -> I18n.t("pick_your_station", "YOUR STATION")
        TopPickKind.MOOD -> I18n.t("pick_mood", "MOOD")
        TopPickKind.ARTIST_AND_SIMILAR -> I18n.t("pick_artist_mix", "ARTIST MIX")
        TopPickKind.DISCOVERY -> I18n.t("pick_discovery", "DISCOVERY STATION")
        TopPickKind.ARTIST -> I18n.t("pick_artist", "ARTIST")
    }
    Column(modifier = modifier.combinedClickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = pick.images.firstOrNull(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = eyebrow,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = pick.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = pick.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
