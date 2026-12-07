package com.aethertube.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParsersTest {

    @Test
    fun `ttml word spans become word timings and bare p becomes a line-synced line`() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="00:00.100" end="00:02.500" ttm:agent="v1">
                  <span begin="00:00.100" end="00:00.400">I </span>
                  <span begin="00:00.400" end="00:01.000">been </span>
                  <span begin="00:01.000" end="00:02.000">dreaming</span>
                </p>
                <p begin="00:03.000" end="00:05.000">Line without words</p>
                <p begin="00:06.000" end="00:07.000" ttm:role="x-translation">skipped</p>
              </div></body>
            </tt>
        """.trimIndent()
        val lines = TtmlParser.parse(xml)
        assertEquals(2, lines.size)
        val first = lines[0]
        assertEquals(100L, first.timeMs)
        assertEquals(listOf("I", "been", "dreaming"), first.words.map { it.text })
        assertEquals(2500L, first.sungUntilMs)
        val second = lines[1]
        assertTrue(second.words.isEmpty())
        assertEquals("Line without words", second.text)
        assertEquals(5000L, second.sungUntilMs)
    }

    @Test
    fun `enhanced lrc glues syllables into words and decodes entities`() {
        val lrc = """
            [00:12.00]Line one
            [00:16.00]<00:16.00>Hell<00:16.50>o <00:17.00>world
        """.trimIndent()
        val lines = EnhancedLrcParser.parse(lrc)
        assertEquals(2, lines.size)
        assertEquals("Line one", lines[0].text)
        assertTrue(lines[0].words.isEmpty())
        assertEquals(listOf("Hello", "world"), lines[1].words.map { it.text })
        assertEquals(16000L, lines[1].words[0].startMs)
        assertEquals(17000L, lines[1].words[0].endMs)
        assertEquals("I'm &amp; fine", EnhancedLrcParser.decodeEntities("I&apos;m &amp;amp; fine"))
    }

    @Test
    fun `karaoke lrc parses qrc style ranges`() {
        val raw = """
            Appname: QRC
            [LyricContent="[1200,2000](1200,600)Hello (1800,600)world"]
        """.trimIndent()
        assertTrue(KaraokeLrc.looksLike(raw))
        val lines = KaraokeLrc.parse(raw)
        assertEquals(1, lines.size)
        assertEquals(listOf("Hello", "world"), lines[0].words.map { it.text })
        assertEquals(2400L, lines[0].words[1].endMs)
    }

    @Test
    fun `plain lrc keeps stamps and unsynced lines carry minus one`() {
        val lrc = """
            [ti:Test]
            [00:01.00]Hello
            [00:03.50]World
            just a plain line
        """.trimIndent()
        val lines = LrcParser.parseLrc(lrc)
        assertEquals(3, lines.size)
        assertEquals(1000L, lines[0].timeMs)
        assertEquals(3500L, lines[1].timeMs)
        assertEquals(-1L, lines[2].timeMs)
        assertEquals("just a plain line", lines[2].text)
        assertTrue(LyricsDoc(lines).synced)
    }

    @Test
    fun `envelope unwraps json carriers and rejects errors`() {
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="00:01.000" end="00:02.000">Hi</p></div></body></tt>"""
        val wrapped = JSONObject().put("ttml", ttml).toString()
        val fromJson = ProviderEnvelope.parse(wrapped)
        assertEquals(1, fromJson?.size)
        assertEquals("Hi", fromJson?.first()?.text)

        assertNull(ProviderEnvelope.parse("""{"success": false}"""))
        assertNull(ProviderEnvelope.parse("""{"error": {"code": 1}}"""))
        assertNull(ProviderEnvelope.parse("""{"detail": "endpoint retired"}"""))

        val plainLrc = "[00:05.00]Straight LRC body"
        val lines = ProviderEnvelope.parse(plainLrc)
        assertEquals(1, lines?.size)
        assertEquals(5000L, lines?.first()?.timeMs)
    }

    @Test
    fun `audio track preference matching covers settings keys and old formats`() {
        assertTrue(audioTrackMatches("language:hi", "language:hi|dubbed"))
        assertTrue(audioTrackMatches("language:hi", "language:hi|original"))
        assertTrue(audioTrackMatches("language:hi|dubbed", "language:hi|dubbed"))
        assertTrue(audioTrackMatches("id:123|name:xyz", "id:123|name:xyz"))
        // Old-format key written as a suffix of the offered key.
        assertTrue(audioTrackMatches("id:123", "id:123|name:xyz"))
        assertFalse(audioTrackMatches("language:hi", "id:5|name:hi"))
        assertFalse(audioTrackMatches(null, "language:hi|dubbed"))
        assertFalse(audioTrackMatches("", "language:hi|dubbed"))
    }

    @Test
    fun `word sync classification drives the chain`() {
        val wordDoc = LyricsDoc(listOf(LyricLine(1000L, "hello", words = listOf(LyricWord(1000L, 1500L, "hello")))), "test")
        assertTrue(wordDoc.wordSynced)
        assertTrue(wordDoc.synced)
        val lineDoc = LyricsDoc(listOf(LyricLine(1000L, "hello")))
        assertFalse(lineDoc.wordSynced)
        assertTrue(lineDoc.synced)
        val plainDoc = LyricsDoc(listOf(LyricLine(-1L, "hello")))
        assertFalse(plainDoc.synced)
    }
}
