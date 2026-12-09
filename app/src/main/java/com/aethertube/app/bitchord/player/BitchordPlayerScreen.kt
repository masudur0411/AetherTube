package com.aethertube.app.bitchord.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.aethertube.app.LikeStatus
import com.aethertube.app.PlayerState
import com.aethertube.app.RoundedHeavy
import com.aethertube.app.VideoItem
import com.aethertube.app.formatDuration
import com.aethertube.app.highResMusicThumbnail
import com.aethertube.app.pressable
import com.aethertube.app.musicui.MeshGradientBackground
import com.aethertube.app.musicui.rememberArtworkColors
import kotlinx.coroutines.launch

/*
 * Ported from BitChord (github.com/kushagrasinghx/BitChord),
 * sharedUi/.../ui/player/NowPlayingScreen.kt — the player screen: the
 * "Playing from <source>" header, the big artwork, title and artist, the
 * one-line lyric preview under the artist, the thin seekbar with elapsed and
 * -remaining times, the big simple transport, the volume bar, and the bottom
 * dock with the lyrics toggle, the output pill and the queue icon. Adapted
 * onto AetherTube's PlayerState as the engine underneath; the Automix,
 * Listen Together, cast, watch, music-video and landscape pieces of BitChord's
 * screen have no counterpart here and are not drawn.
 */
@Composable
fun BitchordPlayerScreen(
    state: PlayerState,
    onCollapse: () -> Unit,
    top: androidx.compose.ui.unit.Dp,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val item = state.current ?: return
    val scope = rememberCoroutineScope()

    var showLyrics by remember(item.id) { mutableStateOf(false) }
    var showQueue by remember(item.id) { mutableStateOf(false) }
    var showOutput by remember(item.id) { mutableStateOf(false) }
    var showTrackMenu by remember(item.id) { mutableStateOf(false) }
    val lyricsMotion = remember { BitchordSheetMotion(scope, { showLyrics }, { showLyrics = it }) }

    val artworkUrl = highResMusicThumbnail(item.thumbnail) ?: com.aethertube.app.sharpenFeedThumbnail(null, item.id)
    val palette = rememberArtworkColors(artworkUrl)
    val systemVolume = remember { MusicStreamVolume(context) }
    val volume = rememberPlayerVolume(scope, systemVolume)
    val scrub = rememberPlayerScrub(item.id, { state.positionMs }, state.durationMs.coerceAtLeast(1L))

    val session = remember(item.id) {
        com.aethertube.app.lyrics.LyricsSession(item.id, item.title, item.channel, item.durationSec)
    }
    LaunchedEffect(item.id) {
        if (session.current == null && !session.loading) session.fetchAuto()
    }
    val currentLine = remember(session.current, state.positionMs, item.id) {
        // 0.0.16: the song's remembered offset shifts the preview line with
        // the lyrics sheet.
        val off = com.aethertube.app.lyrics.LyricsPrefs.offset(item.id)
        session.current?.lines?.lastOrNull { it.timeMs in 0..(state.positionMs - off) }?.text
    }

    Box(Modifier.fillMaxSize().background(c.surface)) {
        MeshGradientBackground(palette = palette, modifier = Modifier.fillMaxSize(), trackKey = item.id)
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = top, bottom = bottom + 12.dp)
                .padding(horizontal = 24.dp),
        ) {
            // Header: where this queue came from, collapse, options.
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Collapse",
                    tint = c.onSurface,
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onCollapse() },
                )
                Text(
                    "Playing from " + (state.musicSource ?: "Music"),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Icon(
                    Icons.Rounded.MoreVert,
                    contentDescription = "Options",
                    tint = c.onSurface,
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showTrackMenu = true },
                )
            }

            Spacer(Modifier.weight(0.45f))

            // The artwork: the still sleeve, or a canvas clip where one resolves.
            Box(
                Modifier
                    .fillMaxWidth(0.9f)
                    .aspectRatio(1f)
                    .align(Alignment.CenterHorizontally)
                    .shadow(28.dp, RoundedCornerShape(24.dp), spotColor = Color.Black.copy(alpha = 0.55f))
                    .clip(RoundedCornerShape(24.dp)),
            ) {
                CanvasArtworkPlayer(
                    canvas = null,
                    isPlaying = state.isPlaying,
                    artworkUrl = artworkUrl,
                    contentDescription = item.title,
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        fontFamily = RoundedHeavy,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 22.sp,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        item.channel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val liked = state.accountState?.like == LikeStatus.Like
                Icon(
                    if (liked) androidx.compose.material.icons.Icons.Rounded.Favorite else androidx.compose.material.icons.Icons.Rounded.FavoriteBorder,
                    contentDescription = "Like",
                    tint = if (liked) Color(0xFFFF2D55) else c.onSurfaceVariant,
                    modifier = Modifier
                        .size(26.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.toggleLike() },
                )
            }

            // The one-line lyric preview, directly under the artist. Tapping it
            // opens the full lyrics sheet.
            AnimatedVisibility(visible = currentLine != null, enter = fadeIn(), exit = fadeOut()) {
                Text(
                    currentLine.orEmpty(),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showLyrics = true }
                        .padding(vertical = 2.dp),
                )
            }

            Spacer(Modifier.height(14.dp))

            val duration = state.durationMs.coerceAtLeast(1L)
            val shown = scrub.shown(state.positionMs, duration)
            ThinSlider(
                value = shown,
                onValueChange = { scrub.drag(it) },
                onValueChangeFinished = { scrub.release { f -> state.seekTo((f * duration).toLong()) } },
                idleHeight = 5.dp,
                activeHeight = 10.dp,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 2.dp, end = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    formatDuration((shown * duration).toLong()),
                    fontSize = 11.5.sp,
                    color = c.onSurfaceVariant.copy(alpha = 0.8f),
                )
                Text(
                    "-" + formatDuration(((1f - shown) * duration).toLong()),
                    fontSize = 11.5.sp,
                    color = c.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }

            Spacer(Modifier.height(10.dp))

            // Big simple transport.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffleEnabled) c.primary else c.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.toggleShuffle() },
                )
                Icon(
                    Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = c.onSurface,
                    modifier = Modifier
                        .size(40.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.skipPrevious() },
                )
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(c.onSurface)
                        .pressable(pressedScale = 0.92f, onClick = state::togglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isBuffering) {
                        CircularProgressIndicator(color = c.surface, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = c.surface,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }
                Icon(
                    Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = c.onSurface,
                    modifier = Modifier
                        .size(40.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.skipNext() },
                )
                Icon(
                    if (state.loopEnabled) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (state.loopEnabled) c.primary else c.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.toggleLoop() },
                )
            }

            Spacer(Modifier.height(16.dp))

            // The volume bar: the music stream's level, tweened as the system reports it.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.VolumeDown,
                    contentDescription = null,
                    tint = c.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(10.dp))
                val level = volume.level.value
                ThinSlider(
                    value = level,
                    onValueChange = { volume.drag(it) },
                    onValueChangeFinished = { volume.release() },
                    idleHeight = 4.dp,
                    activeHeight = 8.dp,
                    activeColor = c.onSurface.copy(alpha = 0.85f),
                    inactiveColor = c.onSurface.copy(alpha = 0.18f),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Icon(
                    Icons.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = c.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(16.dp),
                )
            }

            Spacer(Modifier.weight(1f))

            // Bottom dock: lyrics toggle, output pill, queue.
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Lyrics,
                    contentDescription = "Lyrics",
                    tint = if (showLyrics) c.primary else c.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showLyrics = true },
                )
                val outputs = rememberAudioOutputs()
                val active = outputs.firstOrNull { it.isActive } ?: outputs.firstOrNull()
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(c.onSurface.copy(alpha = 0.08f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showOutput = true }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Speaker,
                        contentDescription = null,
                        tint = c.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        active?.name ?: "This phone",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Icon(
                    Icons.Rounded.QueueMusic,
                    contentDescription = "Queue",
                    tint = c.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showQueue = true },
                )
            }
        }

        if (showTrackMenu) {
            com.aethertube.app.MusicTrackOptionsSheet(
                track = item,
                onPlayNext = { state.playNextMusic(item) },
                onDownloadAudio = {
                    val queued = com.aethertube.app.Downloads.enqueueMusic(item)
                    android.widget.Toast.makeText(
                        context,
                        if (queued) "Downloading audio: ${item.title}" else "Already queued or downloaded",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
                onShare = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, "https://youtu.be/${item.id}")
                    context.startActivity(android.content.Intent.createChooser(send, item.title))
                },
                onDismiss = { showTrackMenu = false },
            )
        }

        if (showQueue) {
            BitchordQueueSheet(
                state = state,
                current = item,
                onDismiss = { showQueue = false },
            )
        }

        if (showOutput) {
            BitchordOutputSheet(onDismiss = { showOutput = false })
        }
    }

    // The full-screen lyrics sheet over the player, opened and closed on
    // BitChord's spring.
    androidx.compose.animation.AnimatedVisibility(
        visible = showLyrics,
        enter = fadeIn(spring(stiffness = 380f)) + androidx.compose.animation.slideInVertically(
            initialOffsetY = { it },
            animationSpec = spring(dampingRatio = 1f, stiffness = 195f),
        ),
        exit = fadeOut(spring(stiffness = 380f)) + androidx.compose.animation.slideOutVertically(
            targetOffsetY = { it },
            animationSpec = spring(dampingRatio = 1f, stiffness = 195f),
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { lyricsMotion.travel = it.height.toFloat() }
                .graphicsLayer { translationY = lyricsMotion.position() }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            lyricsMotion.drag(dragAmount)
                        },
                        onDragEnd = { lyricsMotion.release(0f) },
                        onDragCancel = { lyricsMotion.release(0f) },
                    )
                },
        ) {
        BitchordLyricsScreen(
            item = item,
            state = state,
            artworkUrl = artworkUrl,
            palette = palette,
            onClose = { showLyrics = false },
            motion = lyricsMotion,
        )
        }
    }
}

