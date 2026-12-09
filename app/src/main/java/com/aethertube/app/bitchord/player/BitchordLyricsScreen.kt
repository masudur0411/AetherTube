package com.aethertube.app.bitchord.player

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.aethertube.app.PlayerState
import com.aethertube.app.Downloads
import com.aethertube.app.DownloadStatus
import com.aethertube.app.VideoItem
import com.aethertube.app.lyrics.LyricLine
import com.aethertube.app.lyrics.LyricsDoc
import com.aethertube.app.lyrics.LyricsPrefs
import com.aethertube.app.lyrics.LyricsSession
import com.aethertube.app.lyrics.LyricsTranslation
import com.aethertube.app.lyrics.toEnhancedLrc
import com.aethertube.app.musicui.MeshPalette
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Ported from BitChord (github.com/kushagrasinghx/BitChord), adapted onto
 * AetherTube's own lyrics plumbing (LyricsSession / LyricsRepository were
 * already ported from BitChord in 0.0.12):
 *   sharedUi/.../ui/player/PlayerLyrics.kt  -> the full-screen lyrics sheet:
 *       big lines, the sung line bright and the rest dimmed, over a backdrop
 *       tinted from the artwork, with the translation globe.
 *   sharedUi/.../ui/player/LyricFocus.kt    -> keep every unfinished vocal
 *       visible while a line is still being sung.
 *   LyricsOffsetSheet / offset settings      -> restored (0.0.16): the sheet
 *       carries a per-song offset control, nudged in small steps and shown in
 *       ms, remembered for that song and applied to its saved lyrics too.
 * Word-by-word timing comes from AetherTube's karaoke runs (ported with the
 * lyrics engine in 0.0.12), always on — there is no karaoke chip any more.
 */

/** A downloaded song keeps its lyrics: the .lrc saved beside the download. */
internal class SavedLyrics(private val item: VideoItem) {
    var file: File? = null
        private set

    init {
        val task = Downloads.tasks.firstOrNull { it.videoId == item.id && it.status == DownloadStatus.Complete }
        file = task?.let {
            File(Downloads.currentDownloadDir, it.fileName.substringBeforeLast('.') + ".lrc")
        } ?: File(Downloads.currentDownloadDir, item.id + ".lrc")
    }

    fun exists(): Boolean = file?.exists() == true

    fun read(): LyricsDoc? {
        val f = file ?: return null
        if (!f.exists()) return null
        val lines = runCatching { parseLrc(f.readText()) }.getOrNull().orEmpty()
        return if (lines.isEmpty()) null else LyricsDoc(lines, provider = "Saved with download")
    }

    fun write(doc: LyricsDoc) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(doc.lines.toEnhancedLrc())
        }
    }
}

/** A minimal LRC reader: line stamps, plus the enhanced word stamps when present. */
internal fun parseLrc(text: String): List<LyricLine> {
    val stamp = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
    val wordStamp = Regex("""<(\d+):(\d+)(?:[.:](\d+))?>""")
    val lines = mutableListOf<LyricLine>()
    text.lineSequence().forEach { raw ->
        val marks = stamp.findAll(raw).toList()
        if (marks.isEmpty()) return@forEach
        val bodyStart = marks.last().range.last + 1
        val body = raw.substring(bodyStart).trim()
        if (body.isEmpty()) return@forEach
        val ms = marks.first().let { m ->
            val frac = (m.groupValues[3] + "00").take(3).padEnd(3, '0')
            m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1_000 + frac.toLong()
        }
        val words = wordStamp.findAll(body).map { w ->
            val frac = (w.groupValues[3] + "00").take(3).padEnd(3, '0')
            w.groupValues[1].toLong() * 60_000 + w.groupValues[2].toLong() * 1_000 + frac.toLong()
        }.toList()
        val plain = body.replace(wordStamp, "").trim()
        if (plain.isEmpty()) return@forEach
        val line = if (words.isEmpty()) {
            LyricLine(timeMs = ms, text = plain)
        } else {
            val chunks = wordStamp.split(body).map(String::trim).filter(String::isNotEmpty)
            val run = words.mapIndexed { i, start ->
                val end = words.getOrNull(i + 1) ?: (start + 900)
                LyricWordTriple(start, end, chunks.getOrNull(i) ?: "")
            }
            LyricLine(
                timeMs = ms,
                text = plain,
                words = run.map { com.aethertube.app.lyrics.LyricWord(it.start, it.end, it.text) },
            )
        }
        lines.add(line)
    }
    return lines.sortedBy { it.timeMs }
}

private data class LyricWordTriple(val start: Long, val end: Long, val text: String)

/** Where each word of a line sits in time, from the ported word timings or a proportional split. */
internal data class TimedRun(val startMs: Long, val endMs: Long, val text: String)

internal fun karaokeWordRuns(line: LyricLine, nextLineMs: Long?, durationMs: Long): List<TimedRun>? {
    if (line.timeMs < 0) return null
    line.words.takeIf { it.isNotEmpty() }?.let { words ->
        return words.map { w -> TimedRun(w.startMs, w.endMs, w.text) }
    }
    val words = line.text.split(Regex("\\s+")).filter(String::isNotEmpty)
    if (words.isEmpty()) return null
    val lineEnd = line.sungUntilMs ?: nextLineMs ?: minOf(line.timeMs + 4000, durationMs)
    val span = (lineEnd - line.timeMs).coerceAtLeast(400)
    val totalChars = words.sumOf { it.length }.coerceAtLeast(1)
    var cursor = line.timeMs
    return words.map { word ->
        val slice = (span * word.length / totalChars).coerceAtLeast(120)
        val run = TimedRun(cursor, cursor + slice, word)
        cursor += slice
        run
    }
}

/** Word-by-word colouring: sung words full white, the rest dimmed to the sheet's ink. */
@Composable
private fun KaraokeWord(
    run: TimedRun,
    positionMs: () -> Long,
    bright: Color,
    dim: Color,
) {
    val pos = positionMs()
    val fill = when {
        pos >= run.endMs -> 1f
        pos in run.startMs until run.endMs ->
            ((pos - run.startMs).toFloat() / (run.endMs - run.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        else -> 0f
    }
    Box {
        Text(
            run.text,
            color = dim,
            fontSize = 26.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.ExtraBold,
        )
        if (fill > 0f) {
            Text(
                run.text,
                color = bright,
                fontSize = 26.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        clipRect(right = size.width * fill) { this@drawWithContent.drawContent() }
                    },
            )
        }
    }
}

/**
 * The active line, word by word, so each word fills as it is sung. Same
 * rhythm as the plain line above it: 26.sp on 36.sp, with a word-space
 * between the runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaraokeLine(
    runs: List<TimedRun>,
    positionMs: () -> Long,
    bright: Color,
    dim: Color,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        runs.forEach { run ->
            if (run.text.isEmpty()) return@forEach
            KaraokeWord(run, positionMs, bright, dim)
        }
    }
}

/**
 * BitChord's full-screen lyrics sheet. Lyrics fetch themselves through the
 * ported engine — the listener never picks a source — and a downloaded song
 * keeps its lyrics with the download.
 */
@Composable
fun BitchordLyricsScreen(
    item: VideoItem,
    state: PlayerState,
    artworkUrl: String?,
    palette: MeshPalette,
    onClose: () -> Unit,
    motion: BitchordSheetMotion,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.colorScheme
    val session = remember(item.id) { LyricsSession(item.id, item.title, item.channel, item.durationSec) }
    val saved = remember(item.id) { SavedLyrics(item) }
    val isDownloaded = remember(item.id) {
        Downloads.tasks.any { it.videoId == item.id && it.status == DownloadStatus.Complete }
    }
    var savedDoc by remember(item.id) { mutableStateOf<LyricsDoc?>(null) }
    var translating by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var translated by remember { mutableStateOf<List<LyricLine>?>(null) }
    val context = LocalContext.current

    LaunchedEffect(item.id, isDownloaded) {
        if (isDownloaded && saved.exists()) {
            savedDoc = saved.read()
        }
    }
    LaunchedEffect(item.id, savedDoc) {
        val haveWords = (savedDoc?.wordSynced == true) || (session.current?.wordSynced == true)
        if (!haveWords && session.current == null && !session.loading) session.fetchAuto()
    }
    // The download keeps its lyrics: anything fetched while the song is saved
    // alongside it is written next to the audio file.
    LaunchedEffect(item.id, session.current) {
        val doc = session.current ?: return@LaunchedEffect
        if (isDownloaded && doc.lines.any { it.timeMs >= 0 }) {
            withContext(Dispatchers.IO) { saved.write(doc) }
        }
    }

    // 0.0.16: a word-timed document outranks a merely line-timed one, saved
    // or fetched — the karaoke fill needs real word timings to sit on the
    // singing. A line-timed saved file keeps the song covered until a
    // word-timed source answers.
    val activeDoc = when {
        savedDoc?.wordSynced == true -> savedDoc
        session.current?.wordSynced == true -> session.current
        else -> savedDoc ?: session.current
    }
    val lines = remember(activeDoc, translated) {
        (translated ?: activeDoc?.lines).orEmpty()
    }
    val synced = lines.any { it.timeMs >= 0 }
    val durationMs = state.durationMs.takeIf { it > 0 } ?: (item.durationSec * 1000L)
    // 0.0.16: the song's offset (positive shows the words later) and the
    // frame-driven position the karaoke fill runs on.
    val offset = LyricsPrefs.offset(item.id)
    val smooth = rememberSmoothPositionMs(state)

    fun changeSource() {
        translated = null
        savedDoc = null
        if (session.current == null && !session.loading) scope.launch { session.fetchAuto() }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    (listOf(palette.colors.firstOrNull() ?: Color(0xFF231E2A)) + palette.colors.take(3))
                        .map { it.copy(alpha = 0.92f) } + listOf(Color(0xFF14121A)),
                ),
            ),
    ) {
        if (artworkUrl != null && Build.VERSION.SDK_INT >= 31) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(artworkUrl).size(256).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(48.dp),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(artworkUrl).size(128).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        item.channel,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
                Icon(
                    Icons.Rounded.Language,
                    contentDescription = if (translated == null) "Translate lyrics" else "Show original lyrics",
                    tint = if (translated != null) Color.White else Color.White.copy(alpha = 0.6f),
                    modifier = Modifier
                        .size(26.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            when {
                                translated != null -> translated = null
                                translating -> Unit
                                else -> {
                                    translating = true
                                    val doc = activeDoc ?: run { translating = false; return@clickable }
                                    scope.launch {
                                        val result = LyricsTranslation.translate(
                                            item.id,
                                            doc.lines,
                                            Locale.getDefault().toLanguageTag(),
                                        )
                                        translated = when (result) {
                                            is LyricsTranslation.Result.Translated -> result.lines
                                            else -> null
                                        }
                                        translating = false
                                    }
                                }
                            }
                        },
                )
                Spacer(Modifier.width(12.dp))
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Close lyrics",
                    tint = Color.White,
                    modifier = Modifier
                        .size(30.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onClose() },
                )
            }

            if (synced) {
                // 0.0.16: BitChord's offset control is back. Small steps,
                // shown in ms; remembered per song and applied to that
                // song's saved lyrics too.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Lyrics offset",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${if (offset > 0) "+" else ""}${offset} ms",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Rounded.Remove,
                        contentDescription = "Lyrics earlier",
                        tint = Color.White,
                        modifier = Modifier
                            .size(26.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { LyricsPrefs.setOffset(item.id, offset - 100) },
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "Lyrics later",
                        tint = Color.White,
                        modifier = Modifier
                            .size(26.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { LyricsPrefs.setOffset(item.id, offset + 100) },
                    )
                }
            }

            if (isDownloaded) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Lyrics saved with this download",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 11.5.sp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Change",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { changeSource() },
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            Box(Modifier.fillMaxSize().weight(1f)) {
                when {
                    (session.loading && activeDoc == null) || translating ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                        }
                    lines.isEmpty() ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "No lyrics available for this song.",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 15.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    synced -> BitchordSyncedLyrics(
                        lines = lines,
                        positionMs = { smooth.longValue - offset },
                        durationMs = durationMs,
                        onSeek = { state.seekTo(it) },
                    )
                    else ->
                        LazyColumn(
                            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 24.dp),
                            contentPadding = PaddingValues(bottom = 64.dp),
                        ) {
                            items(lines) { line ->
                                Text(
                                    line.text,
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                )
                            }
                        }
                }
            }
        }
    }
}


/**
 * 0.0.16: frame-driven position while the sheet is open — the player's
 * synced position extrapolated every frame, so the karaoke fill sweeps
 * smoothly instead of stepping with the coarse position sync.
 */
@Composable
private fun rememberSmoothPositionMs(state: PlayerState): androidx.compose.runtime.MutableLongState {
    val pos = remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.current?.id) {
        var base = state.positionMs
        var baseAt = android.os.SystemClock.elapsedRealtime()
        var playing = state.isPlaying
        while (true) {
            withFrameMillis {
                if (state.positionMs != base || state.isPlaying != playing) {
                    base = state.positionMs
                    baseAt = android.os.SystemClock.elapsedRealtime()
                    playing = state.isPlaying
                }
                pos.longValue = if (playing) base + (android.os.SystemClock.elapsedRealtime() - baseAt) else base
            }
        }
    }
    return pos
}

/** BitChord's big lyric rows: the sung line bright and word-coloured, the rest dimmed. */
@Composable
private fun BitchordSyncedLyrics(
    lines: List<LyricLine>,
    positionMs: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val current by remember(lines) {
        derivedStateOf { lines.indexOfLast { it.timeMs in 0..positionMs() } }
    }
    val listState = rememberLazyListState()
    val dragged by listState.interactionSource.collectIsDraggedAsState()

    // Apple Music keeps the line being sung pinned to the middle of the pane
    // and glides there with a soft spring instead of jumping.
    LaunchedEffect(current, dragged) {
        if (current < 0 || dragged) return@LaunchedEffect
        val info = listState.layoutInfo
        val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
        val visible = info.visibleItemsInfo.firstOrNull { it.index == current }
        if (visible != null) {
            val delta = visible.offset + visible.size / 2f - center
            if (kotlin.math.abs(delta) > 1f) {
                listState.animateScrollBy(delta, spring(dampingRatio = 0.9f, stiffness = 210f))
            }
        } else {
            listState.scrollToItem(current)
            val settled = listState.layoutInfo
            val item = settled.visibleItemsInfo.firstOrNull { it.index == current }
            if (item != null) {
                val mid = (settled.viewportStartOffset + settled.viewportEndOffset) / 2f
                listState.animateScrollBy(item.offset + item.size / 2f - mid, spring(dampingRatio = 0.9f, stiffness = 210f))
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val edge = (maxHeight / 2 - 16.dp).coerceAtLeast(20.dp)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = edge, horizontal = 24.dp),
        ) {
            itemsIndexed(lines, key = { i, line -> "$i-${line.timeMs}" }) { index, line ->
                val active = index == current
                val activation by animateFloatAsState(
                    targetValue = if (active) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 430f),
                    label = "lyric-line",
                )
                val runs = remember(line, durationMs) {
                    karaokeWordRuns(line, lines.getOrNull(index + 1)?.timeMs, durationMs)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { if (line.timeMs >= 0) onSeek(line.timeMs) }
                        .padding(vertical = 8.dp)
                        .graphicsLayer {
                            val scale = 0.96f + 0.08f * activation
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                        },
                ) {
                    if (active && runs != null) {
                        // 0.0.16: BitChord's karaoke fill — the sung word
                        // sweeps bright as it is sung instead of flipping
                        // colour at word boundaries.
                        KaraokeLine(
                            runs = runs,
                            positionMs = positionMs,
                            bright = Color.White,
                            dim = Color.White.copy(alpha = 0.4f),
                        )
                    } else {
                        Text(
                            line.text,
                            color = Color.White.copy(alpha = if (active) 1f else 0.42f),
                            fontSize = 26.sp,
                            lineHeight = 36.sp,
                            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
