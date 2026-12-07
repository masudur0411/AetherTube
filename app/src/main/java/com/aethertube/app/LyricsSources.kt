package com.aethertube.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/** Per-install karaoke toggle (Settings lives in the lyrics panel header). */
object LyricsPrefs {
    private const val PREFS = "lyrics_prefs"
    private const val K_KARAOKE = "karaoke_on"
    private var prefs: SharedPreferences? = null

    var karaoke by mutableStateOf(false)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also {
            karaoke = it.getBoolean(K_KARAOKE, false)
        }
    }

    fun updateKaraoke(on: Boolean) {
        karaoke = on
        prefs?.edit()?.putBoolean(K_KARAOKE, on)?.apply()
    }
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

    fun parseLrc(raw: String): List<LyricLine> {
        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { row ->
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
                    timed += LyricLine(minutes * 60_000 + seconds * 1000 + fraction, text)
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
    private const val AGENT = "AetherTube/0.0.3 (https://github.com/masudur0411/AetherTube)"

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

    internal class Lookup(val videoId: String, rawTitle: String, rawArtist: String, val durationSec: Long) {
        val cleanTitle: String = rawTitle
            .replace(Regex("(?i)\\(official.*?\\)|\\[official.*?\\]|\\(audio\\)|\\[audio\\]|\\(video\\)|\\[video\\]|\\(lyric.*?\\)"), "")
            .replace(Regex("(?i)ft\\..*|feat\\..*"), "")
            .trim()
        val cleanArtist: String = rawArtist.split(",", "·", "&", "feat.", "ft.", " - ").firstOrNull()?.trim() ?: rawArtist.trim()
        val durationMs: Long = durationSec * 1000

        /** The recording lrc.red files are filed under; filled in by BiniLyrics' search. */
        var isrc: String? = null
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

    // ---- helpers ----

    private fun get(url: String, userAgent: String = AGENT): String? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }.getOrNull()

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private val ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")

    private fun normalized(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** "Song (Live) - 2011 Remaster" → "song". */
    private fun coreOf(title: String): String =
        normalized(title.replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").substringBefore(" - "))
            .ifEmpty { normalized(title) }

    private fun durationDistance(hitSeconds: Int, lookup: Lookup): Long =
        if (lookup.durationSec > 0 && hitSeconds > 0) kotlin.math.abs(hitSeconds - lookup.durationSec) else 0L

    private fun isInstrumentalNotice(lines: List<LyricLine>): Boolean {
        val sung = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        return sung.isNotEmpty() && sung.all { it.contains(Regex("纯音乐.*欣赏")) }
    }

    // ---- 1. lrc.red ----

    /** Apple Music TTML filed by ISRC. Skipped when no recording is known yet. */
    private suspend fun lrcRed(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val isrc = lookup.isrc?.trim()?.uppercase(Locale.ROOT)?.takeIf { ISRC.matches(it) }
            ?: return@withContext null
        get("https://lrc.red/s/$isrc.ttml")?.let { TtmlParser.parse(it) }
            ?.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
    }

    // ---- 2. BiniLyrics ----

    /**
     * The same Apple catalogue matched on the recording itself, and the source
     * that hands out the ISRC the other Apple-timing sources use.
     */
    private suspend fun biniLyrics(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val url = buildString {
            append("https://lyrics-api.binimum.org/?track=").append(enc(lookup.cleanTitle))
            append("&artist=").append(enc(lookup.cleanArtist))
            if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
        }
        val body = get(url) ?: return@withContext null
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
            ?: return@withContext null
        val hits = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .filter { it.optString("lyricsUrl").isNotBlank() }
        val wantedTitle = coreOf(lookup.cleanTitle)
        val best = hits.filter { hit ->
            coreOf(hit.optString("track_name")) == wantedTitle &&
                durationDistance(hit.optInt("duration", -1), lookup) <= 3
        }.minByOrNull { durationDistance(it.optInt("duration", -1), lookup) } ?: return@withContext null
        lookup.isrc = best.optString("isrc").takeIf { ISRC.matches(it.trim().uppercase(Locale.ROOT)) } ?: lookup.isrc
        get(best.optString("lyricsUrl"))?.let { TtmlParser.parse(it) }
            ?.takeIf { it.isNotEmpty() && !isInstrumentalNotice(it) }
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

    private suspend fun lyricsPlus(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        for (host in LYRICS_PLUS_HOSTS) {
            val url = buildString {
                append(host).append("/v2/lyrics/get?title=").append(enc(lookup.cleanTitle))
                append("&artist=").append(enc(lookup.cleanArtist))
                if (lookup.durationSec > 0) append("&duration=").append(lookup.durationSec)
                lookup.isrc?.let { append("&isrc=").append(enc(it)) }
            }
            val body = get(url) ?: continue
            val json = runCatching { JSONObject(body) }.getOrNull() ?: continue
            val lyrics = json.optJSONArray("lyrics") ?: continue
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
            if (lines.isNotEmpty() && !isInstrumentalNotice(lines)) return@withContext lines.sortedBy { it.timeMs }
        }
        null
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

    private suspend fun kugou(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val keyword = buildString {
            append(lookup.cleanTitle.replace(Regex("[(（].*?[)）]"), "").trim())
            append(" - ")
            append(lookup.cleanArtist.replace(Regex("[(（].*?[)）]"), "").trim())
        }.ifBlank { "${lookup.cleanTitle} ${lookup.cleanArtist}" }
        val search = get("https://mobileservice.kugou.com/api/v3/search/song?version=9108&plat=0&pagesize=8&showtype=0&keyword=${enc(keyword)}")
            ?: return@withContext null
        val info = runCatching { JSONObject(search).optJSONObject("data")?.optJSONArray("info") }.getOrNull()
            ?: return@withContext null
        val song = (0 until info.length()).mapNotNull { info.optJSONObject(it) }
            .filter { it.optString("hash").isNotBlank() }
            .filter { lookup.durationSec <= 0 || durationDistance(it.optInt("duration", 0), lookup) <= 10 }
            .minByOrNull { durationDistance(it.optInt("duration", 0), lookup) } ?: return@withContext null
        val candidate = get("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=${song.optString("hash")}")
            ?.let { body -> runCatching { JSONObject(body).optJSONArray("candidates") }.getOrNull() }
            ?.let { candidates -> (0 until candidates.length()).mapNotNull { candidates.optJSONObject(it) } }
            ?.filter { it.optString("accesskey").isNotBlank() }
            ?.filter { lookup.durationSec <= 0 || durationDistance(it.optInt("duration", 0), lookup) <= 15 }
            ?.minByOrNull { durationDistance(it.optInt("duration", 0), lookup) }
            ?: return@withContext null
        val download = get(
            "https://lyrics.kugou.com/download?fmt=lrc&charset=utf8&client=pc&ver=1" +
                "&id=${candidate.optString("id")}&accesskey=${candidate.optString("accesskey")}",
        ) ?: return@withContext null
        val content = runCatching { JSONObject(download).optString("content") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return@withContext null
        val lrc = runCatching { java.util.Base64.getDecoder().decode(content).toString(Charsets.UTF_8) }
            .getOrNull() ?: return@withContext null
        LrcParser.parseLrc(stripKuGouCredits(lrc))
            .takeIf { it.any { line -> line.timeMs >= 0 } && !isInstrumentalNotice(it) }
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
        val exact = "https://lrclib.net/api/get?track_name=${enc(lookup.cleanTitle)}&artist_name=${enc(lookup.cleanArtist)}"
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

    private suspend fun genius(lookup: Lookup): List<LyricLine>? = withContext(Dispatchers.IO) {
        val query = enc("${lookup.cleanArtist} ${lookup.cleanTitle}".trim())
        val body = get("https://genius.com/api/search/multi?q=$query") ?: return@withContext null
        val sections = runCatching {
            JSONObject(body).optJSONObject("response")?.optJSONArray("sections")
        }.getOrNull() ?: return@withContext null
        val hits = (0 until sections.length()).mapNotNull { sections.optJSONObject(it) }
            .flatMap { section -> section.optJSONArray("hits")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } } ?: emptyList() }
            .mapNotNull { it.optJSONObject("result") }
        val wantedTitle = coreOf(lookup.cleanTitle)
        val wantedArtist = normalized(lookup.cleanArtist)
        val page = hits
            .filter { it.optString("url").isNotBlank() }
            .filter { coreOf(it.optString("title").ifBlank { it.optString("full_title") }) == wantedTitle }
            .firstOrNull { normalized(it.optString("artist_names")).contains(wantedArtist) || wantedArtist.isBlank() }
            ?: return@withContext null
        val html = get("https://genius.com${page.optString("url").takeIf { it.startsWith("/") } ?: ""}") ?: return@withContext null
        val text = extractGeniusText(html) ?: return@withContext null
        LrcParser.plain(text).takeIf { it.isNotEmpty() }
    }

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
            .map { it.replace(Regex("\\s+"), " ").trim() }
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

    /** Automatic: the chain in priority order, stopping at the first word-synced win. */
    suspend fun fetchAuto() {
        if (loading) return
        if (current != null) return
        loading = true
        try {
            for (provider in LyricsProviderName.entries) {
                if (stateOf(provider) == State.NOT_FOUND) continue
                states[provider] = State.LOADING
                val lines = runCatching { LyricsFetchers.fetch(provider, lookup) }.getOrNull()
                if (lines != null && lines.any { it.text.isNotBlank() }) {
                    states[provider] = State.FOUND
                    current = LyricsDoc(lines, provider.label)
                    currentProvider = provider
                    if (provider.wordSynced) break
                } else {
                    states[provider] = State.NOT_FOUND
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
                current = LyricsDoc(lines, provider.label)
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
