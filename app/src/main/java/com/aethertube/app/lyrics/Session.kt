package com.aethertube.app.lyrics

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The lyrics document the panel renders: the winning source's lines and the
 * label it goes by in the picker. Shape-compatible with the old engine's doc,
 * so the karaoke rendering above it needs no rework.
 */
data class LyricsDoc(
    val lines: List<LyricLine>,
    val provider: String? = null,
) {
    val synced: Boolean get() = lines.any { it.timeMs >= 0 }
    val wordSynced: Boolean get() = lines.any { it.isWordSynced }
    val plain: String get() = lines.joinToString("\n") { it.text }
}

/**
 * What the panel itself remembers: karaoke on or off, and — restored in
 * 0.0.16 — each song's lyrics offset, remembered per song: positive shows
 * that song's words later.
 */
object LyricsPrefs {
    private const val PREFS = "lyrics_prefs"
    private const val K_KARAOKE = "karaoke_on"
    private const val K_OFFSET = "offset_"
    private var prefs: SharedPreferences? = null
    private val offsets = mutableStateMapOf<String, Long>()

    var karaoke by mutableStateOf(false)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also {
            karaoke = it.getBoolean(K_KARAOKE, false)
            it.all.forEach { (key, value) ->
                if (key.startsWith(K_OFFSET) && value is Long) offsets[key.removePrefix(K_OFFSET)] = value
            }
        }
    }

    fun updateKaraoke(on: Boolean) {
        karaoke = on
        prefs?.edit()?.putBoolean(K_KARAOKE, on)?.apply()
    }

    /** The song's remembered offset in ms: positive nudges the lyrics later. */
    fun offset(videoId: String): Long = offsets[videoId] ?: 0L

    fun setOffset(videoId: String, ms: Long) {
        val v = ms.coerceIn(-10_000L, 10_000L)
        if (v == 0L) offsets.remove(videoId) else offsets[videoId] = v
        prefs?.edit()?.let { edit ->
            if (v == 0L) edit.remove(K_OFFSET + videoId) else edit.putLong(K_OFFSET + videoId, v)
            edit.apply()
        }
    }
}

/**
 * One playing track's lyrics: automatic race across every source, then the
 * picker's tap-to-switch on top of it. States follow each source live as the
 * race answers, and tapping any source — found, missed or untouched — fetches
 * from that source alone and shows what it returned at once.
 */
class LyricsSession(
    val videoId: String,
    private val rawTitle: String,
    private val rawArtist: String,
    val durationSec: Long,
) {
    enum class State { NOT_TRIED, LOADING, FOUND, NOT_FOUND }

    val states = mutableStateMapOf<LyricsSource, State>()
    var current by mutableStateOf<LyricsDoc?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var currentProvider by mutableStateOf<LyricsSource?>(null)
        private set

    private var autoJob: Job? = null

    private fun mark(source: LyricsSource, state: State) {
        states[source] = state
    }

    /**
     * Automatic: BitChord's race over the app's own source list. A
     * word-synced answer outranks a merely line-synced one, so the karaoke
     * sweep is what a track gets when any source carrying word timings has it.
     */
    suspend fun fetchAuto() {
        if (loading || current != null) return
        loading = true
        states.clear()
        try {
            val result = LyricsRepository.lyrics(
                videoId = videoId,
                title = rawTitle,
                artist = rawArtist,
                durationMs = durationSec * 1000L,
                prioritizeSyllableSync = true,
                onSourceStarted = { mark(it, State.LOADING) },
                onSourceResult = { source, found ->
                    mark(source, if (found != null) State.FOUND else State.NOT_FOUND)
                },
                onSourceCancelled = { mark(it, State.NOT_TRIED) },
            )
            if (result != null && current == null) {
                current = LyricsDoc(result.lines, result.source.label)
                currentProvider = result.source
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        } finally {
            loading = false
        }
    }

    /**
     * Tap-to-switch: fetch this source alone and show what it returned at
     * once, whoever is current. An automatic fetch still running is cancelled
     * so the manual answer cannot be raced by a slower earlier one; a miss
     * leaves the current lyrics untouched.
     */
    suspend fun fetchProvider(source: LyricsSource) = withContext(kotlinx.coroutines.Dispatchers.Main) {
        autoJob?.cancel()
        loading = true
        states[source] = State.LOADING
        try {
            val result = LyricsRepository.lyrics(
                videoId = videoId,
                title = rawTitle,
                artist = rawArtist,
                durationMs = durationSec * 1000L,
                sources = setOf(source),
                order = listOf(source),
            )
            if (result != null) {
                current = LyricsDoc(result.lines, result.source.label)
                currentProvider = result.source
                states[source] = State.FOUND
            } else {
                states[source] = State.NOT_FOUND
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            states[source] = State.NOT_FOUND
        } finally {
            loading = false
        }
    }

    /** Starts the automatic fetch in [scope]; the panel's LaunchedEffect path runs [fetchAuto] directly. */
    fun fetchAutoIn(scope: kotlinx.coroutines.CoroutineScope) {
        if (autoJob?.isActive == true || current != null || loading) return
        autoJob = scope.launch { fetchAuto() }
    }
}
