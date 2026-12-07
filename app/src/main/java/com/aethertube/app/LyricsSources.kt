package com.aethertube.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.StringReader
import org.xml.sax.InputSource
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Multi-source lyrics, ported from BitChord's (GPL-3.0) provider chain.
 *
 * Sources are tried in [LyricsProviderName] declaration order. A source that
 * fails, has no lyrics, or times out (~6s) is skipped and the chain carries
 * on; a word-synced answer wins outright, a line-synced one is kept as the
 * best fallback while the chain keeps looking for something word-timed, and
 * plain text is the last resort.
 */
enum class LyricsProviderName(val label: String, val wordSynced: Boolean) {
    LRC_RED("lrc.red", true),
    BINI_LYRICS("BiniLyrics", true),
    BETTER_LYRICS("BetterLyrics", true),
    BETTER_LYRICS_PORTATO("BetterLyrics Portato", true),
    PAXSENIX_AUTO("PaxSenix (auto)", true),
    PAXSENIX_SPOTIFY("PaxSenix: Spotify", true),
    PAXSENIX_MUSIXMATCH("PaxSenix: Musixmatch", true),
    LYRICS_PLUS("LyricsPlus", true),
    SIMP_MUSIC("SimpMusic", true),
    UNISON("Unison", true),
    YOUTUBE_CAPTIONS("YouTube captions", false),
    YOUTUBE_MUSIC("YouTube Music", false),
    MEGALOBIZ("Megalobiz", false),
    KUGOU("KuGou", false),
    LRCLIB("LRCLIB", false),
    MUSIXMATCH("Musixmatch", false),
    GENIUS("Genius", false),
}

/** Per-install lyric settings (the panel header holds the controls). */
object LyricsPrefs {
    private const val PREFS = "lyrics_prefs"
    private const val K_KARAOKE = "karaoke_on"
    private const val K_OFFSET = "offset_ms"
    private var prefs: SharedPreferences? = null

    var karaoke by mutableStateOf(false)
        private set

    /**
     * The global lyrics offset in milliseconds (BitChord's
     * AppSettings.lyricsOffsetMs): shifted onto every provider's timings at
     * render time, word and line alike. Positive delays the lyrics; the cure
     * when one song's video edit still differs from the lyrics master.
     */
    var offsetMs by mutableStateOf(0)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also {
            karaoke = it.getBoolean(K_KARAOKE, false)
            offsetMs = it.getInt(K_OFFSET, 0).coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        }
    }

    fun updateKaraoke(on: Boolean) {
        karaoke = on
        prefs?.edit()?.putBoolean(K_KARAOKE, on)?.apply()
    }

    fun updateOffset(value: Int) {
        val clamped = value.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        offsetMs = clamped
        prefs?.edit()?.putInt(K_OFFSET, clamped)?.apply()
    }

    const val MIN_OFFSET_MS = -30000
    const val MAX_OFFSET_MS = 30000
}

/**
 * A YouTube title as a lyrics database would have indexed it — BitChord's
 * LyricsQuery. Only credits and packaging come off: who else is on the record,
 * and how the upload was labelled. Anything that names a *different recording*
 * stays — "(Remix)", "(Live)", "(Remastered 2011)" — because a bracket that
 * looks the same is not the same bracket.
 */
internal object LyricsQuery {
    private val CREDITS = listOf(
        // Bracketed credits: (feat. X), [ft. X], (with X).
        Regex("""\s*[(\[]\s*(feat|ft|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
        // The same, unbracketed and running to the end of the title.
        Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE),
        // How the upload was labelled, not what was recorded.
        Regex(
            """\s*[(\[]\s*(official\s*)?(music\s*)?""" +
                """(video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song)\s*[)\]]""",
            RegexOption.IGNORE_CASE,
        ),
        Regex("""\s*[(\[]\s*official\s*[)\]]""", RegexOption.IGNORE_CASE),
    )
    private val NOISE = Regex(
        """\b(?:official\s+(?:music\s+)?(?:video|audio)|lyrical(?:\s+video)?|full\s+song|4k\s+video|hd\s+video|music\s+video)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val PRODUCER_TAGS = Regex("""(?i)\b(?:prod(?:uced)?\.?(?:\s+by)?)\s+.*$""")
    private val WHITESPACE = Regex("""\s+""")
    private const val SEPARATOR = " | "

    fun forSearch(raw: String): String {
        var value = raw.replace(PRODUCER_TAGS, " ")
        CREDITS.forEach { value = it.replace(value, " ") }
        value = value.replace(NOISE, " ").substringBefore(SEPARATOR)
        return value.replace(WHITESPACE, " ").trim().ifBlank { raw.trim() }
    }

    /** The credited artist, with YouTube's auto-channel " - Topic" off. */
    fun forArtist(raw: String): String = raw
        .replace(PRODUCER_TAGS, " ")
        .substringBefore(SEPARATOR)
        .replace(Regex("""\s*-\s*Topic\s*$""", RegexOption.IGNORE_CASE), "")
        .split(",", "·", "&", "feat.", "ft.", " - ")
        .firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: raw.trim()
}

/** One candidate recording, as the matching step sees it. */
internal data class RecordingHit(
    val title: String? = null,
    val artist: String? = null,
    /** Seconds, fractional where the host gives it. */
    val durationSec: Double? = null,
    val isrc: String? = null,
    /** `word` or `line`; the document itself is the authority. */
    val timingType: String? = null,
    val lyricsUrl: String? = null,
)

/** `CC-XXX-YY-NNNNN` without the dashes — an ISRC, and nothing else goes in a path. */
internal val LYRICS_ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")

/** How far a hit's length may be from the playing track's (BitChord's tolerance). */
internal const val LYRICS_DURATION_TOLERANCE_SECONDS = 3.0

/**
 * The video-client veto. A video's edit runs longer than the catalogue master
 * its lyrics belong to (a longer front before the vocals, not a different
 * recording), so on the exact title+artist match a length gap of tens of
 * seconds is real and expected. Duration therefore RANKS the accepted hits
 * and never vetoes one that names the right song: the bound an exact match
 * has to clear is this, not [LYRICS_DURATION_TOLERANCE_SECONDS].
 */
internal const val LYRICS_DURATION_VETO_SECONDS = 20.0

internal fun lyricsNormalized(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("""\p{Mn}+"""), "")
        .lowercase(Locale.ROOT)
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")
        .replace(Regex("""\s+"""), " ")
        .trim()

/** "Song (Live) - 2011 Remaster" → "song". */
internal fun lyricsCoreOf(title: String): String =
    lyricsNormalized(title.replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").substringBefore(" - "))
        .ifEmpty { lyricsNormalized(title) }

/** The version words in the parts [lyricsCoreOf] throws away. */
internal fun lyricsVersionOf(title: String): Set<String> {
    val extras = Regex("""[(\[][^)\]]*[)\]]""").findAll(title).joinToString(" ") { it.value } +
        " " + title.substringAfter(" - ", "")
    return lyricsNormalized(extras).split(' ').filter { it in VERSION_WORDS }.toSet()
}

/** Bracket words that make it a different recording, not a different label. */
private val VERSION_WORDS = setOf(
    "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental",
    "karaoke", "cappella", "acapella", "demo", "edit", "version", "cover",
    "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended",
)

internal fun lyricsArtistsOf(artist: String): Set<String> =
    artist.split(
        Regex(
            """\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""",
            RegexOption.IGNORE_CASE,
        ),
    ).map { lyricsNormalized(it) }.filter { it.isNotEmpty() }.toSet()

/**
 * The hit that is this recording, or null if none of them is sure to be
 * (BitChord's LrcRed.best). A miss is recoverable — the next source gets its
 * turn — and the wrong words scrolling in time with the right song is not, so
 * every test is a requirement rather than a score:
 *
 *  - the title, outside its brackets and any " - " suffix, is the same;
 *  - the words in those brackets that name a different recording are the same
 *    on both sides;
 *  - at least one credited artist is shared;
 *  - the length is within [LYRICS_DURATION_VETO_SECONDS], when both are known.
 *
 * Of the hits that pass, the closest in length wins.
 */
internal fun bestRecordingMatch(
    hits: List<RecordingHit>,
    title: String,
    artist: String,
    durationMs: Long,
): RecordingHit? {
    val wantedTitle = lyricsCoreOf(title)
    val wantedVersion = lyricsVersionOf(title)
    val wantedArtists = lyricsArtistsOf(artist)
    val seconds = durationMs / 1000.0

    fun distance(hit: RecordingHit): Double =
        if (durationMs > 0 && hit.durationSec != null) kotlin.math.abs(hit.durationSec - seconds) else 0.0

    return hits
        .filter { hit ->
            val name = hit.title ?: return@filter false
            hit.isrc?.let { LYRICS_ISRC.matches(it.trim().uppercase(Locale.ROOT)) } == true &&
                lyricsCoreOf(name) == wantedTitle &&
                lyricsVersionOf(name) == wantedVersion &&
                (wantedArtists.isEmpty() || lyricsArtistsOf(hit.artist.orEmpty()).any { it in wantedArtists }) &&
                distance(hit) <= LYRICS_DURATION_VETO_SECONDS
        }
        .minByOrNull(::distance)
}

/**
 * "2:38.961" (LyricsPlus metadata.totalDuration) into whole seconds, 159.
 * Accepts H:MM:SS.mmm and M:SS.mmm; null when absent or unreadable.
 */
internal fun parseTotalDurationSeconds(value: String?): Int? {
    if (value.isNullOrBlank()) return null
    val parts = value.trim().split(':')
    if (parts.isEmpty() || parts.size > 3) return null
    var seconds = 0.0
    for (part in parts) {
        val number = part.toDoubleOrNull() ?: return null
        seconds = seconds * 60.0 + number
    }
    return if (seconds > 0) Math.round(seconds).toInt() else null
}

/** A timed word run: the raw syllable/word with the span of the song it is sung over. */
internal data class TimedRun(val startMs: Long, val endMs: Long, val text: String)

/**
 * Glues timed runs back into words. A word ends at the first whitespace seam
 * after it, whether that whitespace trails a run's own text or opens the next
 * one; a run with no whitespace at either side of the seam is a syllable of a
 * word that carries on.
 */
internal fun wordsFromRuns(runs: List<TimedRun>): List<LyricWord> {
    val words = mutableListOf<LyricWord>()
    var acc = StringBuilder()
    var start = -1L
    var end = -1L
    fun flush() {
        if (acc.isNotBlank()) {
            words += LyricWord(start.coerceAtLeast(0), maxOf(end, start), acc.toString().trim())
        }
        acc = StringBuilder()
    }
    for (index in runs.indices) {
        val run = runs[index]
        if (acc.isEmpty()) start = run.startMs
        acc.append(run.text)
        end = maxOf(end, run.endMs)
        val endsWithSpace = acc.isNotEmpty() && acc.last().isWhitespace()
        val nextStartsWithSpace = runs.getOrNull(index + 1)?.text?.firstOrNull()?.isWhitespace() == true
        if (endsWithSpace || nextStartsWithSpace) flush()
    }
    flush()
    return words
}

/** Apple Music TTML: a <p> per line, one <span> per syllable. Whitespace between spans is the word boundary. */
internal object TtmlParser {
    private class Piece(var text: String, val startMs: Long, val endMs: Long, val timed: Boolean)

    fun parse(xml: String): List<LyricLine> = runCatching {
        val factory = DocumentBuilderFactory.newInstance()
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val paragraphs = document.getElementsByTagName("p")
        val lines = mutableListOf<LyricLine>()
        for (i in 0 until paragraphs.length) {
            val paragraph = paragraphs.item(i) as? Element ?: continue
            // Translations and romanisations are alternate renderings of the same
            // words; they would double the line up.
            val role = attribute(paragraph, "ttm:role")
            if (role == "x-translation" || role == "x-roman") continue
            val begin = attribute(paragraph, "begin")?.let(::time) ?: continue
            val end = attribute(paragraph, "end")?.let(::time)
            val pieces = mutableListOf<Piece>()
            collect(paragraph, pieces)
            if (pieces.none { it.timed }) {
                // Line-synced TTML: a <p> with a stamp and bare text, no spans.
                val text = pieces.joinToString("") { it.text }.trim()
                if (text.isEmpty()) continue
                lines += LyricLine(begin, text, emptyList(), end?.takeIf { it > begin })
            } else {
                val words = mergeWords(pieces)
                if (words.isEmpty()) continue
                lines += LyricLine(
                    timeMs = minOf(begin, words.first().startMs),
                    text = words.joinToString(" ") { it.text },
                    words = words,
                    sungUntilMs = end?.takeIf { it > begin },
                )
            }
        }
        lines.sortedBy { it.timeMs }
    }.getOrDefault(emptyList())

    private fun collect(node: org.w3c.dom.Node, out: MutableList<Piece>) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                val role = attribute(child, "ttm:role")
                if (role == "x-translation" || role == "x-roman") continue
                val begin = attribute(child, "begin")?.let(::time)
                val end = attribute(child, "end")?.let(::time)
                if (begin != null && end != null && !hasTimedChild(child)) {
                    out += Piece(child.textContent.orEmpty(), begin, end, timed = true)
                } else {
                    collect(child, out)
                }
            } else if (child.nodeType == org.w3c.dom.Node.TEXT_NODE) {
                val text = child.textContent.orEmpty()
                if (text.isNotEmpty()) out += Piece(text, -1L, -1L, timed = false)
            }
        }
    }

    private fun hasTimedChild(element: Element): Boolean {
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (attribute(child, "begin")?.isNotBlank() == true || hasTimedChild(child)) return true
        }
        return false
    }

    /** A word ends at the first whitespace after it; untimed text is whitespace between spans or glued onto the current word. */
    private fun mergeWords(pieces: List<Piece>): List<LyricWord> {
        val words = mutableListOf<LyricWord>()
        var acc = StringBuilder()
        var start = -1L
        var end = -1L
        fun flush() {
            if (acc.isNotBlank()) {
                words += LyricWord(start.coerceAtLeast(0), maxOf(end, start), acc.toString().trim())
            }
            acc = StringBuilder()
        }
        for (index in pieces.indices) {
            val piece = pieces[index]
            if (piece.timed) {
                if (acc.isEmpty()) start = piece.startMs
                acc.append(piece.text)
                end = maxOf(end, piece.endMs)
            } else if (piece.text.isNotBlank()) {
                if (acc.isEmpty()) start = piece.startMs.coerceAtLeast(0)
                acc.append(piece.text)
            }
            val endsWithSpace = acc.isNotEmpty() && acc.last().isWhitespace()
            val nextIsUntimedBlank = pieces.getOrNull(index + 1)?.let { !it.timed && it.text.isBlank() } == true
            val nextStartsWithSpace = pieces.getOrNull(index + 1)?.text?.firstOrNull()?.isWhitespace() == true
            if (endsWithSpace || nextIsUntimedBlank || nextStartsWithSpace) flush()
        }
        flush()
        return words
    }

    /** An attribute named with a prefix, read the same way on JVM and Android DOM implementations. */
    private fun attribute(element: Element, name: String): String? {
        element.getAttribute(name).takeIf { it.isNotEmpty() }?.let { return it }
        val local = name.substringAfter(':')
        val attrs = element.attributes ?: return null
        for (i in 0 until attrs.length) {
            val item = attrs.item(i) ?: continue
            if (item.nodeName == name || item.nodeName == local || item.localName == local) {
                return item.nodeValue
            }
        }
        return null
    }

    /** "27.395", "00:27.395" or "01:02:03.4" to milliseconds. */
    private fun time(value: String): Long? {
        val parts = value.trim().split(':')
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { (it * 1000).toLong() }
            2 -> {
                val minutes = parts[0].toLongOrNull() ?: return null
                val seconds = parts[1].toDoubleOrNull() ?: return null
                minutes * 60_000 + (seconds * 1000).toLong()
            }
            3 -> {
                val hours = parts[0].toLongOrNull() ?: return null
                val minutes = parts[1].toLongOrNull() ?: return null
                val seconds = parts[2].toDoubleOrNull() ?: return null
                hours * 3_600_000 + minutes * 60_000 + (seconds * 1000).toLong()
            }
            else -> null
        }
    }
}

/** Enhanced ("A2") LRC: a normal LRC line with a stamp in front of each word. */
internal object EnhancedLrcParser {
    private val LINE = Regex("""^\[(\d{1,3}):(\d{2})[.:](\d{2,3})](.*)$""")
    private val WORD = Regex("""<(\d{1,3}):(\d{2})[.:](\d{2,3})>([^<]*)""")
    private const val TAIL_MS = 800L

    /** Empty when [lrc] carries no word stamps: the caller falls back to plain LRC. */
    fun parse(lrc: String): List<LyricLine> {
        data class Row(val timeMs: Long, val stamps: List<MatchResult>, val plain: String)
        val rows = lrc.lineSequence()
            .mapNotNull { LINE.matchEntire(it.trim()) }
            .map { Row(stamp(it.groupValues[1], it.groupValues[2], it.groupValues[3]), WORD.findAll(it.groupValues[4]).toList(), it.groupValues[4].trim()) }
            .sortedBy { it.timeMs }
            .toList()
        if (rows.none { it.stamps.isNotEmpty() }) return emptyList()

        return rows.mapIndexedNotNull { index, row ->
            if (row.stamps.isEmpty()) {
                val text = decodeEntities(row.plain)
                return@mapIndexedNotNull if (text.isEmpty()) null else LyricLine(row.timeMs, text)
            }
            val lineEnd = rows.getOrNull(index + 1)?.timeMs
                ?: (stamp(row.stamps.last().groupValues[1], row.stamps.last().groupValues[2], row.stamps.last().groupValues[3]) + TAIL_MS)
            val runs = row.stamps.mapIndexed { i, match ->
                val startMs = stamp(match)
                val endMs = row.stamps.getOrNull(i + 1)?.let { stamp(it) } ?: lineEnd
                TimedRun(startMs, endMs, decodeEntities(match.groupValues[4]))
            }
            val words = wordsFromRuns(runs)
            if (words.isEmpty()) return@mapIndexedNotNull null
            LyricLine(
                timeMs = minOf(row.timeMs, words.first().startMs),
                text = words.joinToString(" ") { it.text },
                words = words,
            )
        }
    }

    private fun stamp(match: MatchResult): Long = stamp(match.groupValues[1], match.groupValues[2], match.groupValues[3])

    private fun stamp(minutes: String, seconds: String, fraction: String): Long {
        val fractionMs = if (fraction.length == 3) fraction.toLong() else fraction.toLong() * 10
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs
    }

    /** SimpMusic serves its rich sync HTML-escaped; Metrolist shipped that bug, this is the fix. */
    fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        return text
            .replace(Regex("&#[xX]([0-9a-fA-F]+);")) { entity(it.groupValues[1], 16) }
            .replace(Regex("&#(\\d+);")) { entity(it.groupValues[1], 10) }
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            // Last, so "&amp;#x27;" doesn't decode twice into an apostrophe.
            .replace("&amp;", "&")
    }

    private fun entity(value: String, radix: Int): String {
        val codePoint = value.toIntOrNull(radix) ?: return value
        return if (Character.isValidCodePoint(codePoint)) String(Character.toChars(codePoint)) else value
    }
}

/** QQ/QRC and NetEase YRC: millisecond line and word ranges inside a LyricContent blob. */
internal object KaraokeLrc {
    private val LINE = Regex("""^\[(\d{1,8}),(\d{1,8})](.*)$""")
    private val WORD = Regex("""\((\d{1,8}),(\d{1,8})(?:,\d{1,8})?\)([^()]*)""")
    private val WORD_TIME = Regex("""\(\d{1,8},\d{1,8}(?:,\d{1,8})?\)""")
    private val CONTENT = Regex("""LyricContent\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)

    fun looksLike(raw: String): Boolean {
        val content = lyricContent(raw)
        return content.lineSequence().any { line ->
            LINE.matchEntire(line.trim())?.let { WORD.containsMatchIn(it.groupValues[3]) } == true
        }
    }

    fun parse(raw: String): List<LyricLine> {
        val content = lyricContent(raw)
        return content.lineSequence().mapNotNull { row ->
            val match = LINE.matchEntire(row.trim()) ?: return@mapNotNull null
            val lineStart = match.groupValues[1].toLong()
            val lineDuration = match.groupValues[2].toLong()
            val body = match.groupValues[3]
            val runs = WORD.findAll(body).map {
                val startMs = it.groupValues[1].toLong()
                TimedRun(startMs, startMs + it.groupValues[2].toLong(), EnhancedLrcParser.decodeEntities(it.groupValues[3]))
            }.toList()
            val words = wordsFromRuns(runs)
            if (words.isEmpty()) return@mapNotNull null
            LyricLine(
                timeMs = minOf(lineStart, words.first().startMs),
                text = EnhancedLrcParser.decodeEntities(body.replace(WORD_TIME, "")).trim(),
                words = words,
                sungUntilMs = (lineStart + lineDuration).takeIf { lineDuration > 0 },
            )
        }.filter { it.text.isNotEmpty() }.sortedBy { it.timeMs }.toList()
    }

    private fun lyricContent(raw: String): String =
        CONTENT.find(raw)?.groupValues?.get(1)?.replace("&quot;", "\"")?.replace("&apos;", "'")
            ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&amp;", "&") ?: raw
}

/** Whole-line LRC and plain text. Unsynced lines carry timeMs = -1, as before. */
internal object LrcParser {
    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val META = Regex("""^\[[a-zA-Z#]+:.*]$""")
    private val OFFSET_TAG = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)

    fun parseLrc(raw: String): List<LyricLine> {
        // The file's own [offset:...] tag, honoured rather than dropped: it is
        // the master's statement about how its stamps sit on the audio, in
        // milliseconds. Positive shifts the lyrics earlier (displayed ahead of
        // the stamp), negative the other way.
        var offset = 0L
        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { row ->
            OFFSET_TAG.matchEntire(row.trim())?.let { match ->
                offset = match.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }
            val stamps = TIME_TAG.findAll(row).toList()
            val text = row.replace(TIME_TAG, "").trim()
            if (stamps.isNotEmpty()) {
                if (text.isBlank()) return@forEach
                stamps.forEach { match ->
                    val minutes = match.groupValues[1].toLongOrNull() ?: return@forEach
                    val seconds = match.groupValues[2].toLongOrNull() ?: return@forEach
                    val fractionRaw = match.groupValues[3]
                    val fraction = when (fractionRaw.length) {
                        0 -> 0L
                        1 -> fractionRaw.toLong() * 100
                        2 -> fractionRaw.toLong() * 10
                        else -> fractionRaw.take(3).toLong()
                    }
                    timed += LyricLine(minutes * 60_000 + seconds * 1000 + fraction - offset, text)
                }
            } else if (text.isNotBlank() && !row.trim().matches(META)) {
                plain += LyricLine(-1L, text)
            }
        }
        return timed.sortedBy { it.timeMs } + plain
    }

    fun plain(raw: String): List<LyricLine> {
        if (raw.contains(Regex("""(?i)\b(?:lyrics? (?:not found|unavailable)|error)\b"""))) return emptyList()
        return raw.lineSequence().map(String::trim).filter(String::isNotEmpty)
            .filterNot { it.matches(META) }
            .map { LyricLine(-1L, it) }
            .toList()
    }
}

/**
 * Turns the wire formats used by the smaller providers into lyric lines:
 * JSON envelopes are unwrapped down to their lyric string, which is then
 * routed to the TTML / karaoke-LRC / enhanced-LRC / LRC / plain parsers.
 */
internal object ProviderEnvelope {
    private val KEYS = listOf(
        "ttml", "ttmlContent", "lyrics", "lrc", "content", "text",
        "plainLyrics", "syncedLyrics", "line", "lines", "lyric",
        "data", "result", "response",
    )

    fun parse(raw: String): List<LyricLine>? {
        val content = unwrap(raw) ?: return null
        val lines = when {
            content.contains("<tt ", true) || content.contains("<tt>", true) ||
                content.contains("http://www.w3.org/ns/ttml", true) -> TtmlParser.parse(content)
            KaraokeLrc.looksLike(content) -> KaraokeLrc.parse(content)
            content.trimStart().startsWith("<") -> null
            else -> EnhancedLrcParser.parse(content).takeIf { it.isNotEmpty() }
                ?: LrcParser.parseLrc(content).takeIf { it.isNotEmpty() && it.any { line -> line.timeMs >= 0 } }
                ?: LrcParser.plain(content)
        }
        return lines?.takeIf { found -> found.any { it.text.isNotBlank() } }
    }

    /** Providers sometimes wrap the same lyric string in one or two JSON envelopes. */
    internal fun unwrap(raw: String): String? {
        var value = raw.replace("\uFEFF", "").trim()
        if (value.isBlank()) return null
        val json = runCatching { JSONObject(value) }.getOrNull() ?: return value
        return extract(json)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extract(element: Any?): String? = when (element) {
        null -> null
        is String -> element
        is JSONObject -> {
            if (element.optBoolean("isError")) return null
            val ok = element.opt("ok")
            if (ok != null && ok != JSONObject.NULL && ok.toString() == "false") return null
            val success = element.opt("success")
            if (success != null && success != JSONObject.NULL && success.toString() == "false") return null
            val error = element.opt("error")
            if (error is JSONObject || (error is String && error.isNotBlank()) ||
                (error != null && error != JSONObject.NULL && error.toString() == "true")
            ) return null
            KEYS.firstNotNullOfOrNull { key -> element.opt(key)?.let(::extract) }
        }
        is JSONArray -> {
            (0 until element.length()).mapNotNull { extract(element.opt(it)) }
                .joinToString("\n")
                .takeIf { it.isNotBlank() }
        }
        else -> element.toString()
    }
}

/** The 17 sources, each implemented against the shapes its host answers with today. */
internal object LyricsFetchers {
    private const val AGENT = "AetherTube/0.0.4 (https://github.com/masudur0411/AetherTube)"

    /**
     * A short-lived client: lyric lookups must fail fast so the chain can move
     * on to the next source, and Net.client's retry interceptor would spend the
     * whole budget on one wedged request.
     */
    private val client: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private fun get(url: String, userAgent: String = AGENT): String? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }.getOrNull()

    internal class Lookup(val videoId: String, rawTitle: String, rawArtist: String, val durationSec: Long) {
        val cleanTitle: String = LyricsQuery.forSearch(rawTitle)
        val cleanArtist: String = LyricsQuery.forArtist(rawArtist)
        val durationMs: Long = durationSec * 1000
        /** YouTube metadata carries no album; the parameter stays wired for a host that wants one. */
        val album: String? = null

        /** The recording lrc.red files are filed under; filled in by the identify step. */
        var isrc: String? = null

        /** What the identify step matched, so BiniLyrics need not search twice. */
        var identified: RecordingHit? = null

        /**
         * The total duration the current provider's own metadata reported
         * (LyricsPlus responses carry metadata.totalDuration), in whole
         * seconds. Null when the provider reports none. The lyrics panel turns
         * a large gap against the playing video into its one-line version
         * hint; no auto-shift, the SYNC control stays the user's cure.
         */
        var masterDurationSec: Int? = null
    }

    private fun durationDistance(hitSeconds: Int, lookup: Lookup): Long =
        if (lookup.durationSec > 0 && hitSeconds > 0) kotlin.math.abs(hitSeconds - lookup.durationSec) else 0L

    private fun isInstrumentalNotice(lines: List<LyricLine>): Boolean {
        val sung = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        return sung.isNotEmpty() && sung.all { it.contains(Regex("纯音乐.*欣赏")) }
    }

    suspend fun fetch(provider: LyricsProviderName, lookup: Lookup): List<LyricLine>? = when (provider) {
        LyricsProviderName.LRC_RED -> lrcRed(lookup)
        LyricsProviderName.BINI_LYRICS -> biniLyrics(lookup)
        LyricsProviderName.BETTER_LYRICS -> betterLyrics(lookup, "https://lyrics-api.boidu.dev/getLyrics")
        LyricsProviderName.BETTER_LYRICS_PORTATO -> betterLyrics(lookup, "https://lyrics-api.boidu.dev/qq/getLyrics")
        LyricsProviderName.PAXSENIX_AUTO -> paxSenix(lookup, "getLyrics")
        LyricsProviderName.PAXSENIX_SPOTIFY -> paxSenix(lookup, "getLyricsSpotify")
        LyricsProviderName.PAXSENIX_MUSIXMATCH -> paxSenix(lookup, "getLyricsMusix")
        LyricsProviderName.LYRICS_PLUS -> lyricsPlus(lookup)
        LyricsProviderName.SIMP_MUSIC -> simpMusic(lookup)
        LyricsProviderName.UNISON -> unison(lookup)
        LyricsProviderName.YOUTUBE_CAPTIONS -> youtubeCaptions(lookup)
        LyricsProviderName.YOUTUBE_MUSIC -> youtubeMusic(lookup)
        LyricsProviderName.MEGALOBIZ -> megalobiz(lookup)
        LyricsProviderName.KUGOU -> kugou(lookup)
        LyricsProviderName.LRCLIB -> lrclib(lookup)
        LyricsProviderName.MUSIXMATCH -> musixmatchDirect(lookup)
        LyricsProviderName.GENIUS -> genius(lookup)
    }

    // ---- the identify step (BitChord's LyricsRepository.identify) ----

    /** How long the lookup will wait to find out which recording this is. */
    private const val IDENTIFY_TIMEOUT_MS = 2_500L

    /** Recordings worked out per video id: bounded, least-recently-used, in memory only. */
    private val isrcs: MutableMap<String, String> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(100, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean = size > 100
        },
    )

    private fun remember(videoId: String, isrc: String?) {
        val clean = isrc?.trim()?.uppercase(Locale.ROOT)
        if (clean.isNullOrBlank() || videoId.isEmpty() || !LYRICS_ISRC.matches(clean)) return
        isrcs[videoId] = clean
    }

    /**
     * The one request made before the race: which recording is this? BiniLyrics
     * is asked with the cleaned name and the playing duration, and its match
     * names an ISRC — the one identifier that settles a single apart from its
     * album cut. Every source that can use one then receives it. Capped short:
     * not knowing the recording only puts things back where a fuzzy match
     * would have put them.
     */
    suspend fun identify(lookup: Lookup): RecordingHit? {
        val known = lookup.isrc?.takeIf { it.isNotBlank() } ?: isrcs[lookup.videoId]
        if (known != null) {
            lookup.isrc = known
            return null
        }
        val hit = withTimeoutOrNull(IDENTIFY_TIMEOUT_MS) {
            runCatching { biniSearch(lookup) }.getOrNull()
        } ?: return null
        lookup.identified = hit
        hit.isrc?.takeIf { it.isNotBlank() }?.let {
            lookup.isrc = it.trim().uppercase(Locale.ROOT)
            remember(lookup.videoId, it)
        }
        return hit
    }

    /** BiniLyrics' own search, matched on the recording itself (BitChord's identify). */
    private suspend fun biniSearch(lookup: Lookup): RecordingHit? {
        val url = buildString {
            append("https://lyrics-api.binimum.org/?track=").append(enc(lookup.cleanTitle))
            append("&artist=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
        }
        val body = get(url) ?: return null
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return null
        val hits = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.map { json ->
            RecordingHit(
                title = json.optString("track_name").takeIf { it.isNotEmpty() },
                artist = json.optString("artist_name").takeIf { it.isNotEmpty() },
                durationSec = json.optInt("duration", -1).takeIf { it > 0 }?.toDouble(),
                isrc = json.optString("isrc").takeIf { it.isNotEmpty() },
                lyricsUrl = json.optString("lyricsUrl").takeIf { it.isNotEmpty() },
            )
        }
        return bestRecordingMatch(hits, lookup.cleanTitle, lookup.cleanArtist, lookup.durationMs)
    }

    // ---- 1. lrc.red ----

    /**
     * Apple Music TTML filed by ISRC (BitChord's LrcRed): with a known
     * recording one request names the file. Without one, lrc.red's own search
     * is asked with the title and artist, and the hits are matched here rather
     * than trusted in order — the search is a free-text one and ranks covers
     * and remixes above the song itself.
     */
    private suspend fun lrcRed(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val known = lookup.isrc?.trim()?.uppercase(Locale.ROOT)?.takeIf { LYRICS_ISRC.matches(it) }
        known?.let { lrcRedDocument("https://lrc.red/s/$it.ttml") }?.let { return@withContext it }

        val hit = lrcRedSearch(lookup) ?: return@withContext null
        val found = hit.isrc?.trim()?.uppercase(Locale.ROOT)
            ?.takeIf { LYRICS_ISRC.matches(it) && it != known } ?: return@withContext null
        lrcRedDocument("https://lrc.red/s/$found.ttml")
    }

    private suspend fun lrcRedDocument(url: String): List<LyricLine>? =
        get(url)?.let { TtmlParser.parse(it) }?.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }

    private fun lrcRedSearch(lookup: Lookup): RecordingHit? {
        val body = get("https://lrc.red/search.json?q=${enc("${lookup.cleanTitle} ${lookup.cleanArtist}".trim())}")
            ?: return null
        val hits = runCatching { JSONObject(body).optJSONArray("hits") }.getOrNull() ?: return null
        val candidates = (0 until hits.length()).mapNotNull { hits.optJSONObject(it) }.map { json ->
            RecordingHit(
                title = json.optString("title").takeIf { it.isNotEmpty() },
                artist = json.optString("artist").takeIf { it.isNotEmpty() },
                durationSec = json.optDouble("duration").takeIf { !it.isNaN() && it > 0 },
                isrc = json.optString("isrc").takeIf { it.isNotEmpty() },
            )
        }
        return bestRecordingMatch(candidates, lookup.cleanTitle, lookup.cleanArtist, lookup.durationMs)
    }

    // ---- 2. BiniLyrics ----

    /**
     * The same Apple catalogue matched on the recording itself. The identify
     * step already asked this very search for the whole chain; when it ran,
     * this fetches the document it found rather than searching twice.
     */
    private suspend fun biniLyrics(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val hit = lookup.identified ?: biniSearch(lookup) ?: return@withContext null
        val url = hit.lyricsUrl ?: return@withContext null
        hit.isrc?.takeIf { it.isNotBlank() }?.let {
            lookup.isrc = it.trim().uppercase(Locale.ROOT)
            remember(lookup.videoId, it)
        }
        lrcRedDocument(url)
    }

    // ---- 3 & 4. BetterLyrics / Portato ----

    private suspend fun betterLyrics(lookup: Lookup, endpoint: String): List<LyricLine>? = withContext(Dispatchers.IO) {
        val url = buildString {
            append(endpoint).append("?s=").append(enc(lookup.cleanTitle))
            append("&a=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&d=").append(lookup.durationSec)
        }
        get(url)?.let { ProviderEnvelope.parse(it) }
            ?.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
    }

    // ---- 5, 6 & 7. PaxSenix ----

    private suspend fun paxSenix(lookup: Lookup, path: String): List<LyricLine>? = withContext(Dispatchers.IO) {
        val body = get("https://lyrics.paxsenix.org/$path?q=${enc("${lookup.cleanTitle} ${lookup.cleanArtist}")}") ?: return@withContext null
        if (body.isBlank()) return@withContext null
        ProviderEnvelope.parse(body)
            ?.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
    }

    // ---- 8. LyricsPlus ----

    private val LYRICS_PLUS_HOSTS = listOf(
        "https://lyricsplus.prjktla.my.id",
        "https://lyricsplus.atomix.one",
        "https://lyricsplus.binimum.org",
        "https://lyricsplus.prjktla.workers.dev",
        "https://lyrics-plus-backend.vercel.app",
        "https://lyricsplus-seven.vercel.app",
    )

    /**
     * Syllable-timed lyrics from LyricsPlus, the open backend behind the
     * YouLy+ extension (BitChord's LyricsPlus). It aggregates Apple Music, QQ
     * Music and Musixmatch, and its mirrors are volunteer-run — mostly
     * rate-limited, out of credit or simply gone at any given moment. The
     * extension's answer, copied here: ask all of them at once and take the
     * first real answer, then remember the winner so the next track goes
     * straight to a host that was up a minute ago.
     */
    private val lyricsPlusLastGood = AtomicReference<String?>(null)

    private suspend fun lyricsPlus(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val hosts = lyricsPlusLastGood.get()
            ?.let { last -> listOf(last) + LYRICS_PLUS_HOSTS.filterNot { it == last } }
            ?: LYRICS_PLUS_HOSTS
        val pending = hosts.map { host -> host to async { lyricsPlusFetch(host, lookup) } }.toMutableList()
        try {
            // Take the first mirror to answer with something usable rather
            // than the first to answer at all — a mirror that 404s this track
            // shouldn't beat one that has it.
            while (pending.isNotEmpty()) {
                val (host, lines) = select {
                    pending.forEach { (host, job) -> job.onAwait { host to it } }
                }
                pending.removeAll { it.first == host }
                if (!lines.isNullOrEmpty()) {
                    lyricsPlusLastGood.set(host)
                    return@withContext lines.sortedBy { it.timeMs }
                }
            }
            null
        } finally {
            pending.forEach { it.second.cancel() }
        }
    }

    private suspend fun lyricsPlusFetch(host: String, lookup: Lookup): List<LyricLine>? {
        // The real duration rides along in seconds — the backend matches
        // against that length, which is what keeps a different edit of the
        // song (a longer intro, a radio cut) from answering. The ISRC goes
        // alongside the name rather than instead of it: this backend
        // aggregates several catalogues, and the ones with no ISRC index
        // still need something to match on.
        val url = buildString {
            append(host).append("/v2/lyrics/get?title=").append(enc(lookup.cleanTitle))
            append("&artist=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
            lookup.album?.let { append("&album=").append(enc(it)) }
            lookup.isrc?.let { append("&isrc=").append(enc(it)) }
        }
        val body = get(url) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val lyrics = json.optJSONArray("lyrics") ?: return null
        lookup.masterDurationSec =
            parseTotalDurationSeconds(json.optJSONObject("metadata")?.optString("totalDuration"))
        val lines = (0 until lyrics.length()).mapNotNull { i ->
            val line = lyrics.optJSONObject(i) ?: return@mapNotNull null
            val start = line.optLong("time", -1L)
            if (start < 0) return@mapNotNull null
            val lineDuration = line.optLong("duration", 0L).takeIf { it > 0 }?.let { start + it }
            val syllabus = line.optJSONArray("syllabus")
            val words = if (syllabus != null) wordsFromRuns(
                (0 until syllabus.length()).mapNotNull { k ->
                    syllabus.optJSONObject(k)?.let { syllable ->
                        val text = syllable.optString("text")
                        if (text.isEmpty()) null
                        else {
                            val syllableStart = syllable.optLong("time", start)
                            TimedRun(syllableStart, syllableStart + syllable.optLong("duration", 0L), text)
                        }
                    }
                },
            ) else emptyList()
            val text = line.optString("text").trim()
            when {
                words.isNotEmpty() -> LyricLine(minOf(start, words.first().startMs), words.joinToString(" ") { it.text }, words, lineDuration)
                text.isNotBlank() -> LyricLine(start, text, emptyList(), lineDuration)
                else -> null
            }
        }.filter { it.text.isNotBlank() }
        return lines.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
    }

    // ---- 9. SimpMusic ----

    /** Matched on the video id, so it cannot return the wrong edit. */
    private suspend fun simpMusic(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        if (lookup.videoId.isBlank()) return@withContext null
        val body = get(
            "https://api-lyrics.simpmusic.org/v1/${lookup.videoId}",
            userAgent = "SimpMusic v0.3.4 (github.com/maxrave-dev/SimpMusic)",
        ) ?: return@withContext null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
        if (!json.optBoolean("success")) return@withContext null
        val data = json.optJSONArray("data") ?: return@withContext null
        val track = (0 until data.length()).mapNotNull { data.optJSONObject(it) }
            .filter { lookup.durationSec <= 0 || durationDistance(it.optInt("duration", 0), lookup) <= 10 }
            .minByOrNull { durationDistance(it.optInt("duration", 0), lookup) } ?: return@withContext null
        val richSync = track.optString("richSyncLyrics").takeIf { it.isNotBlank() }
        val synced = track.optString("syncedLyrics").takeIf { it.isNotBlank() }
        val lines = richSync?.let { EnhancedLrcParser.parse(it).takeIf { found -> found.isNotEmpty() } }
            ?: synced?.let { LrcParser.parseLrc(it).takeIf { found -> found.isNotEmpty() } }
        lines?.takeIf { !isInstrumentalNotice(it) }
    }

    // ---- 10. Unison ----

    private suspend fun unison(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val url = buildString {
            append("https://unison.boidu.dev/lyrics?song=").append(enc(lookup.cleanTitle))
            append("&artist=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
        }
        val body = get(url) ?: return@withContext null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
        if (!json.optBoolean("success", false)) return@withContext null
        val data = json.optJSONObject("data") ?: return@withContext null
        val text = data.optString("lyrics").takeIf { it.isNotBlank() } ?: return@withContext null
        val lines = when {
            data.optString("format").equals("ttml", true) -> TtmlParser.parse(text)
            data.optString("syncType").equals("plain", true) -> LrcParser.plain(text)
            else -> EnhancedLrcParser.parse(text).takeIf { it.isNotEmpty() }
                ?: LrcParser.parseLrc(text).takeIf { it.isNotEmpty() }
                ?: LrcParser.plain(text)
        }
        lines.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
    }

    // ---- 11. YouTube captions ----

    private suspend fun youtubeCaptions(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val tracks = CaptionTracks.load(lookup.videoId).orEmpty()
        val track = tracks.firstOrNull { !it.autoGenerated } ?: tracks.firstOrNull() ?: return@withContext null
        val vtt = get(track.url) ?: return@withContext null
        parseVtt(vtt).takeIf { it.isNotEmpty() }
    }

    private fun parseVtt(vtt: String): List<LyricLine> {
        val cue = Regex("""(\d{1,2}):(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[.,](\d{3})""")
        val out = mutableListOf<LyricLine>()
        var start = -1L
        var end = -1L
        val text = StringBuilder()
        fun flush() {
            val body = text.toString().replace(Regex("<[^>]*>"), "").replace("\n", " ").trim()
            if (start >= 0 && body.isNotBlank()) {
                // Caption cues repeat a carried-over line; keep only new words.
                val previous = out.lastOrNull()
                if (previous == null || !body.equals(previous.text, true)) {
                    out += LyricLine(start, body, emptyList(), end.takeIf { it > start })
                }
            }
            text.setLength(0)
            start = -1L
            end = -1L
        }
        vtt.lineSequence().forEach { row ->
            val match = cue.find(row)
            when {
                match != null -> {
                    flush()
                    start = match.groupValues[1].toLong() * 3_600_000 + match.groupValues[2].toLong() * 60_000 +
                        match.groupValues[3].toLong() * 1000 + match.groupValues[4].toLong()
                    end = match.groupValues[5].toLong() * 3_600_000 + match.groupValues[6].toLong() * 60_000 +
                        match.groupValues[7].toLong() * 1000 + match.groupValues[8].toLong()
                }
                row.isBlank() -> flush()
                start >= 0 && !row.startsWith("NOTE") && !row.startsWith("WEBVTT") &&
                    !row.startsWith("Kind:") && !row.startsWith("Language:") ->
                    text.append(row.trim()).append('\n')
            }
        }
        flush()
        return out.sortedBy { it.timeMs }
    }

    // ---- 12. YouTube Music ----

    private suspend fun youtubeMusic(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        InnerTube.ytmLyrics(lookup.videoId)?.lines?.takeIf { it.isNotEmpty() }
    }

    // ---- 13. Megalobiz ----

    private suspend fun megalobiz(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val search = get("https://www.megalobiz.com/search/all?q=${enc("${lookup.cleanArtist} ${lookup.cleanTitle}".trim())}")
            ?: return@withContext null
        val path = Regex("""href=["'](/lrc/maker/download/[^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(search)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@withContext null
        val page = get("https://www.megalobiz.com$path") ?: return@withContext null
        val raw = Regex("""<pre[^>]*>([\s\S]*?)</pre>""", RegexOption.IGNORE_CASE)
            .find(page)?.groupValues?.get(1)
            ?: return@withContext null
        val lrc = raw.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("<[^>]*>"), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        LrcParser.parseLrc(lrc).takeIf { it.any { line -> line.timeMs >= 0 } }
    }

    // ---- 14. KuGou ----

    /**
     * Line-synced lyrics from KuGou's public mobile/lyrics endpoints (BitChord's
     * KuGou): search the song for its audio fingerprint (`hash`), search lyrics
     * candidates against that hash, then download the winner. Hashes are
     * restricted to cuts within 8 seconds of the playing track, closest first —
     * otherwise the first result for a common title is as likely to be a cover
     * or a remix as the right recording. A keyword search carrying the
     * duration is the fallback that catches everything the first two miss.
     */
    private suspend fun kugou(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val keyword = buildString {
            append(lookup.cleanTitle.replace(Regex("""[(（].*?[)）]"""), "").trim())
            append(" - ")
            append(lookup.cleanArtist.replace(Regex("""[(（].*?[)）]"""), "").trim())
        }.ifBlank { "${lookup.cleanTitle} ${lookup.cleanArtist}" }
        val seconds = lookup.durationSec.toInt()

        val candidate = kugouSongHashes(keyword, seconds)
            ?.firstNotNullOfOrNull { hash -> kugouLyricCandidates(hash, null, -1)?.firstOrNull() }
            ?: kugouLyricCandidates(null, keyword, seconds)?.firstOrNull()
            ?: return@withContext null
        val download = get(
            "https://lyrics.kugou.com/download?fmt=lrc&charset=utf8&client=pc&ver=1" +
                "&id=${enc(candidate.first)}&accesskey=${enc(candidate.second)}",
        ) ?: return@withContext null
        val content = runCatching { JSONObject(download).optString("content") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return@withContext null
        val lrc = runCatching { java.util.Base64.getDecoder().decode(content).toString(Charsets.UTF_8) }
            .getOrNull() ?: return@withContext null
        LrcParser.parseLrc(stripKuGouCredits(lrc))
            .takeIf { it.any { line -> line.timeMs >= 0 } && !isInstrumentalNotice(it) }
    }

    private fun kugouSongHashes(keyword: String, seconds: Int): List<String>? {
        val body = get(
            "https://mobileservice.kugou.com/api/v3/search/song?version=9108&plat=0" +
                "&pagesize=8&showtype=0&keyword=${enc(keyword)}",
        ) ?: return null
        val info = runCatching { JSONObject(body).optJSONObject("data")?.optJSONArray("info") }.getOrNull()
            ?: return null
        return (0 until info.length()).mapNotNull { info.optJSONObject(it) }
            .filter { it.optString("hash").isNotBlank() }
            .filter { seconds <= 0 || kotlin.math.abs(it.optInt("duration", -1) - seconds) <= 8 }
            .sortedBy { kotlin.math.abs(it.optInt("duration", 0) - seconds) }
            .map { it.optString("hash") }
    }

    private fun kugouLyricCandidates(hash: String?, keyword: String?, seconds: Int): List<Pair<String, String>>? {
        val builder = StringBuilder("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc")
        when {
            hash != null -> builder.append("&hash=").append(enc(hash))
            keyword != null -> {
                builder.append("&keyword=").append(enc(keyword))
                if (seconds > 0) builder.append("&duration=").append(seconds * 1000)
            }
            else -> return null
        }
        val body = get(builder.toString()) ?: return null
        val candidates = runCatching { JSONObject(body).optJSONArray("candidates") }.getOrNull() ?: return null
        return (0 until candidates.length()).mapNotNull { candidates.optJSONObject(it) }
            .filter { it.optString("accesskey").isNotBlank() && it.optString("id").isNotBlank() }
            .map { it.optString("id") to it.optString("accesskey") }
    }

    /** KuGou files open and close with uncredited label lines carrying a real timestamp; cut them. */
    private fun stripKuGouCredits(raw: String): String {
        val stamped = raw.lineSequence().filter { Regex("""\[\d{2}:\d{2}\.\d{2,3}].*""").matches(it) }.toList()
        if (stamped.isEmpty()) return raw
        val credit = Regex(""".+][^\[]+[:：].+""")
        val headLimit = minOf(30, stamped.lastIndex)
        val headCut = (headLimit downTo 0).firstOrNull { credit.matches(stamped[it]) }?.let { it + 1 } ?: 0
        val body = stamped.drop(headCut)
        val tailLimit = minOf(30, body.lastIndex)
        val tailCut = (0..tailLimit).firstOrNull { credit.matches(body[body.lastIndex - it]) }?.let { it + 1 } ?: 0
        return body.dropLast(tailCut).joinToString("\n")
    }

    // ---- 15. LRCLIB ----

    private suspend fun lrclib(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        // The exact get is keyed on artist + title + duration, so the playing
        // track's real length rides along; the fuzzy search behind it prefers
        // whichever hit is closest in length, same song, different edit.
        val exact = buildString {
            append("https://lrclib.net/api/get?track_name=").append(enc(lookup.cleanTitle))
            append("&artist_name=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
        }
        get(exact)?.let { body ->
            val json = runCatching { JSONObject(body) }.getOrNull()
            json?.optString("syncedLyrics")?.takeIf { it.isNotBlank() }
                ?.let { LrcParser.parseLrc(it).takeIf { found -> found.any { line -> line.timeMs >= 0 } } }
                ?.let { return@withContext it }
            json?.optString("plainLyrics")?.takeIf { it.isNotBlank() }
                ?.let { LrcParser.plain(it).takeIf { found -> found.isNotEmpty() } }
                ?.let { return@withContext it }
        }
        val search = get("https://lrclib.net/api/search?q=${enc("${lookup.cleanTitle} ${lookup.cleanArtist}")}")
            ?: return@withContext null
        if (!search.trimStart().startsWith("[")) return@withContext null
        val entries = runCatching { JSONArray(search) }.getOrNull() ?: return@withContext null
        var best: List<LyricLine>? = null
        var bestDelta = Long.MAX_VALUE
        var plain: List<LyricLine>? = null
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            entry.optString("syncedLyrics").takeIf { it.isNotBlank() }?.let { raw ->
                LrcParser.parseLrc(raw).takeIf { found -> found.any { line -> line.timeMs >= 0 } }
            }?.let { lines ->
                val delta = if (lookup.durationSec > 0 && entry.optLong("duration", -1) > 0) {
                    kotlin.math.abs(entry.optLong("duration", 0) - lookup.durationSec)
                } else {
                    0L
                }
                if (delta < bestDelta) {
                    bestDelta = delta
                    best = lines
                }
            }
            if (plain == null) {
                entry.optString("plainLyrics").takeIf { it.isNotBlank() }?.let { raw ->
                    LrcParser.plain(raw).takeIf { found -> found.isNotEmpty() }
                }?.let { plain = it }
            }
        }
        (best ?: plain)?.takeIf { !isInstrumentalNotice(it) }
    }

    // ---- 16. Musixmatch (direct) ----

    /**
     * Musixmatch's own API needs an authorized developer key; none is
     * configured in this build, so the source stays listed but skips
     * silently. The PaxSenix Musixmatch route usually covers the catalogue.
     */
    private val MUSIXMATCH_KEY: String? = null

    private suspend fun musixmatchDirect(lookup: Lookup): List<LyricLine>? {
        if (MUSIXMATCH_KEY.isNullOrBlank()) return null
        return null
    }

    // ---- 17. Genius ----

    /**
     * Web scraper for Genius.com (BitChord's Genius): the last resort when no
     * timed source has the track. The multi-search is asked with several
     * cleaned shapes of the name, and the best candidate is matched by score
     * rather than trusted in order — translations, tracklists and album-art
     * pages are penalised, exact title and artist matches win. The lyric
     * containers are then stripped of markup, section headers kept.
     */
    private suspend fun genius(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        runCatching { geniusScrape(lookup) }.getOrNull()
    }

    private fun geniusScrape(lookup: Lookup): List<LyricLine>? {
        val cleanTitle = geniusClean(lookup.cleanTitle)
        val cleanArtist = geniusClean(lookup.cleanArtist)

        // If the title is in "Artist - Title" format, extract both parts.
        val titleParts = if (cleanTitle.contains(GENIUS_TITLE_SEPARATOR)) {
            cleanTitle.split(GENIUS_TITLE_SEPARATOR, limit = 2)
        } else null
        val extractedTitle = when {
            titleParts != null && titleParts[0].trim().equals(cleanArtist, ignoreCase = true) -> titleParts[1].trim()
            titleParts != null && titleParts[1].trim().equals(cleanArtist, ignoreCase = true) -> titleParts[0].trim()
            titleParts != null && titleParts[0].isNotBlank() && titleParts[1].isNotBlank() -> titleParts[1].trim()
            else -> cleanTitle
        }
        val extractedArtist = when {
            titleParts != null && titleParts[0].trim().equals(cleanArtist, ignoreCase = true) -> cleanArtist
            titleParts != null && titleParts[1].trim().equals(cleanArtist, ignoreCase = true) -> cleanArtist
            titleParts != null && cleanArtist.isBlank() -> titleParts[0].trim()
            else -> cleanArtist
        }
        val titleWithoutBrackets = extractedTitle
            .replace(GENIUS_BRACKETED, " ")
            .replace(GENIUS_NON_ALPHANUMERIC, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val attempts = mutableListOf<Triple<String, String, String>>()
        if (extractedArtist.isNotBlank() && extractedTitle.isNotBlank()) {
            attempts += Triple("${extractedArtist} ${extractedTitle}".trim(), extractedTitle, extractedArtist)
        }
        if (extractedArtist.isNotBlank() && titleWithoutBrackets.isNotBlank() && titleWithoutBrackets != extractedTitle) {
            attempts += Triple("${extractedArtist} ${titleWithoutBrackets}".trim(), titleWithoutBrackets, extractedArtist)
        }
        if (cleanTitle != extractedTitle) {
            attempts += Triple("${cleanArtist} ${cleanTitle}".trim(), cleanTitle, cleanArtist)
            attempts += Triple(cleanTitle, extractedTitle, extractedArtist)
        }
        if (titleWithoutBrackets.isNotBlank()) {
            attempts += Triple(titleWithoutBrackets, titleWithoutBrackets, extractedArtist)
        } else if (extractedTitle.isNotBlank()) {
            attempts += Triple(extractedTitle, extractedTitle, extractedArtist)
        }

        val songUrl = attempts.distinctBy { it.first }
            .firstNotNullOfOrNull { (query, title, artist) -> geniusSongUrl(query, title, artist) }
            ?: return null
        val html = get(songUrl) ?: return null
        val text = extractGeniusText(html) ?: return null
        return LrcParser.plain(text).takeIf { it.isNotEmpty() }
    }

    private fun geniusSongUrl(query: String, targetTitle: String, targetArtist: String): String? {
        val body = get("https://genius.com/api/search/multi?q=${enc(query)}") ?: return null
        return runCatching {
            val root = JSONObject(body)
            val sections = root.optJSONObject("response")?.optJSONArray("sections") ?: return null
            for (i in 0 until sections.length()) {
                val section = sections.optJSONObject(i) ?: continue
                if (section.optString("type") != "song") continue
                val hits = section.optJSONArray("hits") ?: continue
                val candidates = (0 until hits.length()).mapNotNull { hits.optJSONObject(it)?.optJSONObject("result") }
                val best = geniusBestMatch(candidates, targetTitle, targetArtist) ?: continue
                return best.optString("url").takeIf { it.isNotBlank() }
            }
            null
        }.getOrNull()
    }

    private fun geniusBestMatch(candidates: List<JSONObject>, targetTitle: String, targetArtist: String): JSONObject? {
        if (candidates.isEmpty()) return null
        val normTitle = targetTitle.lowercase(Locale.ROOT)
        val normArtist = targetArtist.lowercase(Locale.ROOT)
        var best: JSONObject? = null
        var bestScore = 0
        for (item in candidates) {
            val title = item.optString("title").lowercase(Locale.ROOT)
            val artist = item.optString("artist_names").lowercase(Locale.ROOT)
            var score = 0
            val titleMatches = normTitle.isNotBlank() &&
                (title == normTitle || title.contains(normTitle) || normTitle.contains(title))
            val artistMatches = normArtist.isNotBlank() &&
                (artist == normArtist || artist.contains(normArtist) || normArtist.contains(artist))
            if (!titleMatches && !artistMatches) continue
            if (title == normTitle) score += 50 else if (titleMatches) score += 25
            if (artistMatches) score += if (artist == normArtist) 40 else 20
            // Penalize translations / instrumentals / reviews unless specifically requested.
            val path = item.optString("path")
            if (path.contains("translation", ignoreCase = true) && !normTitle.contains("translation")) score -= 30
            if (path.contains("türkçe", ignoreCase = true) || path.contains("polskie-tlumaczenie", ignoreCase = true)) score -= 40
            if (path.contains("tracklist", ignoreCase = true) || path.contains("album-art", ignoreCase = true)) score -= 50
            if (score > bestScore) {
                bestScore = score
                best = item
            }
        }
        return best
    }

    private fun geniusClean(text: String): String = text
        .replace(GENIUS_DECORATIVE, " ")
        .replace(GENIUS_NOISE, " ")
        .replace(GENIUS_PRODUCER_TAGS, " ")
        .substringBefore(" | ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifBlank { text.trim() }

    private val GENIUS_TITLE_SEPARATOR = Regex("""\s*[-–—:]\s*""")
    private val GENIUS_DECORATIVE = Regex("""[♪♫★☆【】《》「」~_]""")
    private val GENIUS_PRODUCER_TAGS = Regex("""(?i)\b(?:prod(?:uced)?\.?(?:\s+by)?)\s+.*$""")
    private val GENIUS_NOISE = Regex(
        """\s*[(\[]\s*(?:from|feat\.?|ft\.?|featuring|with|prod\.?|produced by|official|lyrical|video|audio|remix|music video|visualizer|mv|hd|4k|hq|full song)[^)\]]*[)\]]|""" +
            """\s*\b(?:official\s+(?:music\s+)?(?:video|audio)|lyrical(?:\s+video)?|full\s+song|4k\s+video|hd\s+video|music\s+video)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val GENIUS_BRACKETED = Regex("""\s*[(\[].*?[)\]]""")
    private val GENIUS_NON_ALPHANUMERIC = Regex("""[^\p{L}\p{N}\s]""")

    /** Genius lyric containers, stripped of markup; a last-resort plain-text source. */
    private fun extractGeniusText(html: String): String? {
        val cleaned = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("(?i)</div>"), "\n")
            .replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        if (!cleaned.contains("data-lyrics-container", true) && !html.contains("data-lyrics-container", true)) return null
        // The lyrics live after the song title's "Lyrics" heading and before the
        // trailing "Embed" footer; section markers like [Chorus] are kept.
        val start = Regex("(?i)\\blyrics\\b").findAll(cleaned).lastOrNull()?.range?.last ?: return null
        val end = Regex("(?i)\\bembed\\b").find(cleaned.substring(start))?.range?.first?.let { start + it } ?: cleaned.length
        val body = cleaned.substring(start + "Lyrics".length, end)
        val lines = body.lineSequence()
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.equals("You might also like", true) }
            .toList()
        return lines.takeIf { it.size >= 4 }?.joinToString("\n")
    }
}

/**
 * Per-song lyric state for one video: the winning document, which provider it
 * came from, and each source's state for the provider picker. Sessions are
 * kept per video id (also the lyrics cache), so reopening lyrics is instant
 * and the picker states reset when the song changes.
 */
class LyricsSession internal constructor(
    val videoId: String,
    private val rawTitle: String,
    private val rawArtist: String,
    val durationSec: Long,
) {
    enum class State { NOT_TRIED, LOADING, FOUND, NOT_FOUND }

    val states = mutableStateMapOf<LyricsProviderName, State>()
    var current by mutableStateOf<LyricsDoc?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var currentProvider by mutableStateOf<LyricsProviderName?>(null)
        private set

    private val lookup by lazy { LyricsFetchers.Lookup(videoId, rawTitle, rawArtist, durationSec) }

    private fun stateOf(provider: LyricsProviderName): State = states[provider] ?: State.NOT_TRIED

    /**
     * Automatic: BitChord's race. Every source is asked at once, but their
     * answers are taken in priority order — a lower-priority source finishing
     * first never preempts one still pending ahead of it, and a track with no
     * lyrics anywhere costs one wait, not one round trip per source.
     *
     * The pick: the first word-synced result wins outright; failing that, a
     * line-synced one is kept only as the fallback while the rest are still
     * awaited, and plain text comes last. Genius is skipped entirely once any
     * timed result exists, and being a web scraper it only starts when the
     * pick actually reaches it. Race losers are cancelled, and their picker
     * state returns to not fetched.
     */
    suspend fun fetchAuto() {
        if (loading) return
        if (current != null) return
        loading = true
        try {
            val lookup = this.lookup
            coroutineScope {
                // The identify step, before anybody is asked for words: which
                // recording is this? What it finds rides along to every
                // source that can use it.
                runCatching { LyricsFetchers.identify(lookup) }.getOrNull()

                val jobs = LyricsProviderName.entries.map { provider ->
                    provider to async(
                        Dispatchers.IO,
                        start = if (provider == LyricsProviderName.GENIUS) CoroutineStart.LAZY else CoroutineStart.DEFAULT,
                    ) {
                        states[provider] = State.LOADING
                        try {
                            val lines = runCatching { LyricsFetchers.fetch(provider, lookup) }.getOrNull()
                            if (lines != null && lines.any { it.text.isNotBlank() }) {
                                states[provider] = State.FOUND
                                lines
                            } else {
                                states[provider] = State.NOT_FOUND
                                null
                            }
                        } catch (cancelled: CancellationException) {
                            // A race loser is not a miss; turn it back into not fetched.
                            states.remove(provider)
                            throw cancelled
                        } catch (_: Exception) {
                            states[provider] = State.NOT_FOUND
                            null
                        }
                    }
                }
                try {
                    var lineSynced: Pair<LyricsProviderName, List<LyricLine>>? = null
                    var plain: Pair<LyricsProviderName, List<LyricLine>>? = null
                    for ((provider, job) in jobs) {
                        // A timed result already in hand: Genius is never asked.
                        if ((lineSynced ?: plain) != null && provider == LyricsProviderName.GENIUS) continue
                        val lines = runCatching { job.await() }.getOrNull() ?: continue
                        if (lines.any { it.isWordSynced }) {
                            current = LyricsDoc(
                                lines,
                                provider.label,
                                (lookup.masterDurationSec).takeIf { provider == LyricsProviderName.LYRICS_PLUS },
                            )
                            currentProvider = provider
                            return@coroutineScope
                        }
                        if (lines.any { it.timeMs > 0 }) {
                            if (lineSynced == null) lineSynced = provider to lines
                        } else if (plain == null) {
                            plain = provider to lines
                        }
                    }
                    (lineSynced ?: plain)?.let { (provider, lines) ->
                        current = LyricsDoc(
                            lines,
                            provider.label,
                            (lookup.masterDurationSec).takeIf { provider == LyricsProviderName.LYRICS_PLUS },
                        )
                        currentProvider = provider
                    }
                } finally {
                    // Whoever lost the race is no longer worth waiting on, and
                    // coroutineScope will not return while they are still running.
                    jobs.forEach { it.second.cancel() }
                }
            }
        } finally {
            loading = false
        }
    }

    /** Provider picker: fetch from one source only; the current lyrics stay until something is found. */
    suspend fun fetchProvider(provider: LyricsProviderName) {
        if (stateOf(provider) == State.LOADING) return
        states[provider] = State.LOADING
        try {
            val lines = runCatching { LyricsFetchers.fetch(provider, lookup) }.getOrNull()
            if (lines != null && lines.any { it.text.isNotBlank() }) {
                states[provider] = State.FOUND
                current = LyricsDoc(
                    lines,
                    provider.label,
                    (lookup.masterDurationSec).takeIf { provider == LyricsProviderName.LYRICS_PLUS },
                )
                currentProvider = provider
            } else {
                states[provider] = State.NOT_FOUND
            }
        } finally {
            if (stateOf(provider) == State.LOADING) states[provider] = State.NOT_FOUND
        }
    }
}

/** Session holder, keyed by video id; also serves as the per-video lyrics cache. */
object LyricsProviders {
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, LyricsSession>()
    private const val MAX_SESSIONS = 10

    fun sessionFor(videoId: String, title: String, artist: String, durationSec: Long): LyricsSession {
        val existing = sessions[videoId]
        if (existing != null) return existing
        val created = LyricsSession(videoId, title, artist, durationSec)
        val raced = sessions.putIfAbsent(videoId, created) ?: created
        if (sessions.size > MAX_SESSIONS) {
            sessions.keys.toList().take(sessions.size - MAX_SESSIONS).forEach { sessions.remove(it) }
        }
        return raced
    }
}
