package com.aethertube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import android.widget.Toast
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember

/**
 * Mix design system: a Netflix x YouTube look. Fixed palette, cards on a
 * near-black background, red accent, big rounded surfaces.
 */
object Mix {
    val Bg = Color(0xFF0A0A0C)
    val Card = Color(0xFF141417)
    val CardHigh = Color(0xFF1A1A1F)
    val CardHighest = Color(0xFF212126)
    val Chip = Color(0xFF26262B)
    val Border = Color(0xFF232329)
    val BorderStrong = Color(0xFF2C2C31)
    val Accent = Color(0xFFE50914)
    val Text1 = Color(0xFFF5F5F7)
    val Text2 = Color(0xFFA3A3AB)
}

/** True on tablets and TVs: the Mix wide layouts kick in. */
@Composable
fun isMixWide(): Boolean =
    TvMode.isTv || LocalConfiguration.current.screenWidthDp >= 600

/** Wide-screen feed card: thumbnail on top, title + channel under it. */
@Composable
fun MixWideCard(video: VideoItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val menu = LocalVideoMenu.current
    Column(
        modifier
            .prefetchOnPress(video.id)
            .pressable(pressedScale = 0.97f, onLongClick = { menu(video) }, onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
            Thumbnail(video.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = video.id)
            DurationPill(video.durationSec, Modifier.align(Alignment.BottomEnd).padding(6.dp), small = true, isLive = video.isLive)
            ResumeBar(video.id, Modifier.align(Alignment.BottomStart))
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Text(
                video.title,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = c.onSurface,
                modifier = Modifier.weight(1f),
            )
            MixOverflowButton(video)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelAvatar(video.feedAvatar(), video.channel, size = 20)
            Spacer(Modifier.width(6.dp))
            Text(
                video.channel,
                fontSize = 11.5.sp,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            mixMetaLine(video),
            fontSize = 11.5.sp,
            color = c.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Chip colours that stay readable in BOTH themes: no dark blocks on white. */
fun mixChipBg(selected: Boolean, dark: Boolean): Color = when {
    selected -> if (dark) Color.White else Color.Black
    dark -> Mix.Chip
    else -> Color(0xFFF0F0F0)
}

fun mixChipFg(selected: Boolean, dark: Boolean): Color = when {
    selected -> if (dark) Color.Black else Color.White
    dark -> Color.White
    else -> Color(0xFF0F0F0F)
}

@Composable
fun MixSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 9.dp),
        fontWeight = FontWeight.Bold,
        fontSize = 15.5.sp,
        letterSpacing = (-0.1).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun mixMetaLine(video: VideoItem): String {
    val views = if (video.isLive) {
        video.views.takeIf { it >= 0 }?.let { "${formatCount(it)} watching" } ?: "Live"
    } else {
        video.views.takeIf { it >= 0 }?.let { "${formatCount(it)} views" }
    }
    val parts = listOfNotNull(
        views,
        if (!video.isLive) video.uploaded?.takeIf { it.isNotBlank() } else null,
    )
    return parts.joinToString(" · ").ifBlank { video.channel }
}

/** Feed row: thumbnail left, rounded 10dp, title + avatar + channel/views on the right. */
@Composable
fun MixVideoRow(
    video: VideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val menu = LocalVideoMenu.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .prefetchOnPress(video.id)
            .pressable(pressedScale = 0.985f, onLongClick = { menu(video) }, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(152.dp)) {
            Thumbnail(
                video.thumbnail,
                Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                radius = 10,
                videoId = video.id,
            )
            DurationPill(video.durationSec, Modifier.align(Alignment.BottomEnd).padding(5.dp), small = true, isLive = video.isLive)
            ResumeBar(video.id, Modifier.align(Alignment.BottomStart))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                video.title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelAvatar(video.feedAvatar(), video.channel, size = 22)
                Spacer(Modifier.width(7.dp))
                Text(
                    mixMetaLine(video),
                    color = c.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) trailing() else MixOverflowButton(video)
    }
}

/** Small overflow button that opens the same video menu as the row's long-press. */
@Composable
private fun MixOverflowButton(video: VideoItem) {
    val c = MaterialTheme.colorScheme
    val menu = LocalVideoMenu.current
    Box(
        Modifier
            .size(40.dp)
            .pressable { menu(video) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MoreVert, "More options", tint = c.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** Home FEATURED hero: full-width poster card, bottom gradient, Play + My List. */
@Composable
fun MixFeaturedHero(video: VideoItem, onOpen: (VideoItem) -> Unit, onSignIn: () -> Unit = {}) {
    val menu = LocalVideoMenu.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var remoteInList by remember(video.id) { mutableStateOf(false) }
    LaunchedEffect(video.id, Account.signedIn, MyList.loaded) {
        if (!Account.signedIn) {
            remoteInList = false
            return@LaunchedEffect
        }
        if (!MyList.loaded) {
            remoteInList = withContext(Dispatchers.IO) {
                runCatching { InnerTube.isInWatchLater(video.id) }.getOrDefault(false)
            }
        }
    }
    // One source of truth: once My List is loaded the hero reads it, so a
    // removal anywhere (menu, My List screen) flips the hero back without a
    // restart; before it loads, the live Watch Later check answers.
    val inList = if (MyList.loaded) video.id in MyList.ids else remoteInList
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Box(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .then(if (isMixWide()) Modifier.height(340.dp) else Modifier.aspectRatio(16f / 9f))
                .clip(RoundedCornerShape(20.dp))
                .prefetchOnPress(video.id)
                .pressable(pressedScale = 0.99f, onLongClick = { menu(video) }, onClick = { onOpen(video) }),
        ) {
            Thumbnail(video.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = video.id)
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.5f to Color.Black.copy(alpha = 0.2f),
                            1f to Color.Black.copy(alpha = 0.88f),
                        ),
                    ),
            )
            DurationPill(video.durationSec, Modifier.align(Alignment.TopEnd).padding(10.dp), isLive = video.isLive)
            Column(Modifier.align(Alignment.BottomStart).padding(13.dp)) {
                Text(
                    "FEATURED",
                    color = Mix.Accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.2.sp,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    video.title,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    lineHeight = 22.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier
                            .pressable { onOpen(video) }
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.White)
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Row(
                        Modifier
                            .pressable {
                                if (!Account.signedIn) {
                                    onSignIn()
                                    return@pressable
                                }
                                val add = !inList
                                scope.launch {
                                    runCatching { InnerTube.setInWatchLater(video.id, add) }
                                        .onSuccess {
                                            if (MyList.loaded) {
                                                if (add) MyList.markAdded(video) else MyList.markRemoved(video.id)
                                            } else {
                                                remoteInList = add
                                            }
                                            Toast.makeText(
                                                context,
                                                if (add) "Saved to My List" else "Removed from My List",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                }
                            }
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mix.Chip)
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (inList) Icons.Rounded.Check else Icons.Rounded.Add,
                            null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (inList) "In My List" else "My List",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

/** MY LIST card: thumbnail + title + channel, used on Home and in Library. */
@Composable
fun MixMyListCard(video: VideoItem, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(248.dp)
            .prefetchOnPress(video.id)
            .pressable(pressedScale = 0.97f, onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
            Thumbnail(video.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = video.id)
            DurationPill(video.durationSec, Modifier.align(Alignment.BottomEnd).padding(6.dp), small = true, isLive = video.isLive)
        }
        Spacer(Modifier.height(7.dp))
        Text(
            video.title,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelAvatar(video.feedAvatar(), video.channel, size = 20)
            Spacer(Modifier.width(5.dp))
            Text(
                video.channel,
                color = c.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** HOME row: My List, fed by the same Watch Later state as Library and the hero. */
@Composable
fun MixMyListRow(videos: List<VideoItem>, onOpen: (VideoItem) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        MixSectionTitle("My List")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(videos, key = { "ml-${it.id}" }) { video ->
                MixMyListCard(video) { onOpen(video) }
            }
        }
    }
}

/** TOP 10 row: horizontal posters with big outlined red numbers. */
@Composable
fun MixTop10Row(videos: List<VideoItem>, onOpen: (VideoItem) -> Unit) {
    val strokeW = with(LocalDensity.current) { 3.dp.toPx() }
    Column(Modifier.fillMaxWidth()) {
        MixSectionTitle("Top 10 today")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(videos.take(10), key = { _, v -> "top10-${v.id}" }) { index, video ->
                Box(
                    Modifier
                        .width(126.dp)
                        .height(192.dp)
                        .pressable(pressedScale = 0.96f) { onOpen(video) },
                ) {
                    Thumbnail(
                        video.thumbnail,
                        Modifier
                            .padding(start = 24.dp)
                            .fillMaxSize()
                            .clip(RoundedCornerShape(9.dp)),
                        radius = 0,
                        videoId = video.id,
                    )
                    Text(
                        (index + 1).toString(),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .zIndex(1f)
                            .padding(bottom = 2.dp),
                        style = TextStyle(
                            fontFamily = RoundedHeavy,
                            fontWeight = FontWeight.Black,
                            fontSize = 86.sp,
                            color = Mix.Accent,
                            drawStyle = Stroke(width = strokeW, join = StrokeJoin.Round),
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Shorts row: portrait cards with views + title over a bottom gradient. */
@Composable
fun MixShortsRow(shorts: List<VideoItem>, onOpenShort: (VideoItem) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        MixSectionTitle("Shorts")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            items(shorts.take(12), key = { "mixshorts-${it.id}" }) { short ->
                Box(
                    Modifier
                        .width(112.dp)
                        .pressable(pressedScale = 0.96f) { onOpenShort(short) },
                ) {
                    Thumbnail(short.thumbnail, Modifier.fillMaxWidth().aspectRatio(9f / 16f), radius = 9, videoId = short.id)
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f)),
                            ),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                        if (short.views > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(11.dp))
                                Spacer(Modifier.width(2.dp))
                                Text(formatCount(short.views), color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Spacer(Modifier.height(3.dp))
                        }
                        Text(
                            short.title,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Continue watching: history items that still have a saved position. */
fun mixContinueVideos(): List<VideoItem> =
    WatchHistory.videos
        .filter { !it.isShort && ResumeStore.progress(it.id) != null }
        .take(12)

@Composable
fun MixContinueRow(videos: List<VideoItem>, onOpen: (VideoItem) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        MixSectionTitle("Continue watching")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(videos, key = { "cw-${it.id}" }) { video ->
                Column(
                    Modifier
                        .width(248.dp)
                        .prefetchOnPress(video.id)
                        .pressable(pressedScale = 0.97f) { onOpen(video) },
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                        Thumbnail(video.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = video.id)
                        DurationPill(video.durationSec, Modifier.align(Alignment.BottomEnd).padding(6.dp), small = true, isLive = video.isLive)
                        ResumeBar(video.id, Modifier.align(Alignment.BottomStart))
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        video.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelAvatar(video.feedAvatar(), video.channel, size = 20)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            video.channel,
                            color = c.onSurfaceVariant,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}


/** Horizontal poster row (More Like This). */
@Composable
fun MixPosterRow(videos: List<VideoItem>, onOpen: (VideoItem) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(videos.take(12), key = { "poster-${it.id}" }) { video ->
            Column(
                Modifier
                    .width(112.dp)
                    .prefetchOnPress(video.id)
                    .pressable(pressedScale = 0.96f) { onOpen(video) },
            ) {
                Thumbnail(video.thumbnail, Modifier.fillMaxWidth().aspectRatio(2f / 3f), radius = 9, videoId = video.id)
                Spacer(Modifier.height(5.dp))
                Text(
                    video.title,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Red-tinted entry card that opens the karaoke lyrics panel. */
@Composable
fun MixLyricsCard(onOpen: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .fillMaxWidth()
            .pressable(onClick = onOpen)
            .clip(RoundedCornerShape(12.dp))
            .background(Mix.Accent.copy(alpha = 0.14f))
            .border(1.dp, Mix.Accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = Mix.Accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("Karaoke Lyrics", color = c.onSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("Word-synced karaoke", color = c.onSurfaceVariant, fontSize = 11.5.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}
