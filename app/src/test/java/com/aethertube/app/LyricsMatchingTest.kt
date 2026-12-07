package com.aethertube.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The identify/matching port (BitChord's LrcRed.best, LyricsQuery) and the offset tag. */
class LyricsMatchingTest {

    private fun hit(title: String?, artist: String?, durationSec: Double?, isrc: String? = "INL100901234") =
        RecordingHit(title = title, artist = artist, durationSec = durationSec, isrc = isrc)

    @Test
    fun `closest duration wins among matching recordings`() {
        val picked = bestRecordingMatch(
            listOf(hit("Song", "Artist", 205.0), hit("Song", "Artist", 201.0)),
            title = "Song", artist = "Artist", durationMs = 202_000,
        )
        assertEquals(201.0, picked?.durationSec ?: -1.0, 0.0)
    }

    @Test
    fun `a different version is rejected`() {
        assertNull(
            bestRecordingMatch(
                listOf(hit("Song (Live)", "Artist", 202.0)),
                title = "Song", artist = "Artist", durationMs = 202_000,
            ),
        )
    }

    @Test
    fun `same version on both sides passes`() {
        val picked = bestRecordingMatch(
            listOf(hit("Song (Live)", "Artist", 202.0)),
            title = "Song (Live)", artist = "Artist", durationMs = 202_000,
        )
        assertEquals(202.0, picked?.durationSec ?: -1.0, 0.0)
    }

    @Test
    fun `artist must be shared`() {
        assertNull(
            bestRecordingMatch(
                listOf(hit("Song", "Someone Else", 202.0)),
                title = "Song", artist = "Artist", durationMs = 202_000,
            ),
        )
    }

    @Test
    fun `an exact match survives a video edit longer than the master`() {
        // The real case: video 165 s, catalogue master 158.961 s (~6 s apart).
        val picked = bestRecordingMatch(
            listOf(hit("Song", "Artist", 159.0)),
            title = "Song", artist = "Artist", durationMs = 165_000,
        )
        assertEquals(159.0, picked?.durationSec ?: -1.0, 0.0)
    }

    @Test
    fun `outside the duration tolerance is rejected`() {
        assertNull(
            bestRecordingMatch(
                listOf(hit("Song", "Artist", 228.0)),
                title = "Song", artist = "Artist", durationMs = 202_000,
            ),
        )
    }

    @Test
    fun `closest duration wins among exact matches`() {
        val picked = bestRecordingMatch(
            listOf(hit("Song", "Artist", 159.0), hit("Song", "Artist", 164.0)),
            title = "Song", artist = "Artist", durationMs = 165_000,
        )
        assertEquals(164.0, picked?.durationSec ?: -1.0, 0.0)
    }

    @Test
    fun `total duration metadata parses`() {
        assertEquals(159, parseTotalDurationSeconds("2:38.961"))
        assertEquals(165, parseTotalDurationSeconds("2:45"))
        assertEquals(2746, parseTotalDurationSeconds("45:45.5"))
        assertEquals(3605, parseTotalDurationSeconds("1:00:05.0"))
        assertNull(parseTotalDurationSeconds(null))
        assertNull(parseTotalDurationSeconds(""))
        assertNull(parseTotalDurationSeconds("not a time"))
        assertNull(parseTotalDurationSeconds("0:00.000"))
    }

    @Test
    fun `a hit without an isrc is not a candidate`() {
        assertNull(
            bestRecordingMatch(
                listOf(hit("Song", "Artist", 202.0, isrc = null)),
                title = "Song", artist = "Artist", durationMs = 202_000,
            ),
        )
    }

    @Test
    fun `credits come off the title for search`() {
        assertEquals("Chalo Door Kahin", LyricsQuery.forSearch("Chalo Door Kahin (Official Video)"))
        assertEquals("Dracula", LyricsQuery.forSearch("Dracula (feat. JENNIE)"))
    }

    @Test
    fun `youtube topic suffix comes off the artist`() {
        assertEquals("Samar Jafri", LyricsQuery.forArtist("Samar Jafri - Topic"))
    }

    @Test
    fun `lrc offset tag shifts the stamps`() {
        assertEquals(500L, LrcParser.parseLrc("[offset:500]\n[00:01.00]Hello").first().timeMs)
        assertEquals(1250L, LrcParser.parseLrc("[offset:-250]\n[00:01.00]Hello").first().timeMs)
    }

    @Test
    fun `no offset tag leaves the stamps alone`() {
        assertEquals(1000L, LrcParser.parseLrc("[00:01.00]Hello").first().timeMs)
    }
}
