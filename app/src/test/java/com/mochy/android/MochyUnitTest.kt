package com.mochy.android

import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.groupLexicalWords
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.online.YouTubeMusicClient
import com.mochy.android.playback.PreviousAction
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MochyUnitTest {
    @Test
    fun parsesSyncedAndMultiTimestampLrc() {
        val raw = """
            [ti:Test Song]
            [00:10.50][00:30.00]Chorus line
            [00:15.25]Second line
        """.trimIndent()
        val parsed = LrcParser.parse(raw)
        assertTrue(parsed.isSynced)
        assertFalse(parsed.isWordSynced)
        assertEquals(3, parsed.lines.size)
        assertEquals(10_500L, parsed.lines[0].startMs)
        assertEquals(15_250L, parsed.lines[1].startMs)
        assertEquals(30_000L, parsed.lines[2].startMs)
        assertEquals(0, LrcParser.activeLineIndex(parsed, 12_000L))
        assertEquals(1, LrcParser.activeLineIndex(parsed, 20_000L))
        assertEquals(2, LrcParser.activeLineIndex(parsed, 31_000L))
    }

    @Test
    fun parsesEnhancedWordLevelLrc() {
        val raw = "[00:01.00]<00:01.00>Hello <00:01.50>world"
        val parsed = LrcParser.parse(raw)
        assertTrue(parsed.isSynced)
        assertTrue(parsed.isWordSynced)
        assertEquals("Hello world", parsed.lines[0].text)
        assertEquals(2, parsed.lines[0].words.size)
        assertEquals(1_000L, parsed.lines[0].words[0].startMs)
        assertEquals(1_500L, parsed.lines[0].words[0].endMs)
    }

    @Test
    fun parsesLyricsPlusAppleWordJsonAndSongwriters() {
        val json = """
            {
              "type": "Word",
              "metadata": {"source": "Apple", "songWriters": ["Kevin Parker"]},
              "lyrics": [
                {
                  "time": 380, "duration": 1600, "text": "'Cause I was unsure",
                  "element": {"singer": "v1"},
                  "syllabus": [
                    {"time": 380, "duration": 250, "text": "'Cause "},
                    {"time": 630, "duration": 240, "text": "I "},
                    {"time": 870, "duration": 260, "text": "un"},
                    {"time": 1130, "duration": 850, "text": "sure"}
                  ]
                },
                {
                  "time": 2100, "duration": 900, "text": "Oh yeah",
                  "element": {"singer": "v2", "isBackground": false},
                  "syllabus": [{"time": 2100, "duration": 400, "text": "Oh "}, {"time": 2500, "duration": 500, "text": "yeah"}]
                }
              ]
            }
        """.trimIndent()
        val parsed = LrcParser.parseLyricsPlusJson(json)
        assertTrue(parsed.isWordSynced)
        assertTrue(parsed.isOfficialTtml)
        assertEquals(1000, parsed.qualityScore)
        assertEquals(listOf("Kevin Parker"), parsed.songWriters)
        assertEquals(2, parsed.lines.size)
        assertFalse(parsed.lines[0].isDuetRight)
        assertTrue(parsed.lines[1].isDuetRight)
        // "un" + "sure" grouped into ONE non-breaking lexical word!
        assertEquals(3, parsed.lines[0].wordGroups.size)
        assertEquals(2, parsed.lines[0].wordGroups[2].syllables.size)
    }

    @Test
    fun parsesTtmlWithDuetAndBackgroundVocals() {
        val ttml = """
            <tt><body><div>
              <p begin="00:01.000" end="00:03.500" ttm:agent="v1">
                <span begin="00:01.000" end="00:01.500">You </span>
                <span begin="00:01.500" end="00:02.500">shine</span>
                <span begin="00:02.500" end="00:03.500" ttm:role="x-bg">bright</span>
              </p>
              <p begin="00:04.000" end="00:06.000" ttm:agent="v2">
                <span begin="00:04.000" end="00:05.000">Yeah</span>
              </p>
            </div></body></tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(ttml)
        assertTrue(parsed.isWordSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals("bright", parsed.lines[0].backgroundText)
        assertFalse(parsed.lines[0].isDuetRight)
        assertTrue(parsed.lines[1].isDuetRight)
    }

    @Test
    fun groupsConsecutiveSyllablesWithoutBreakingWords() {
        val groups = groupLexicalWords(
            listOf(
                LyricWord("eu", 0, 100),
                LyricWord("tha", 100, 200),
                LyricWord("nized ", 200, 400),
                LyricWord("yeah", 400, 700),
            ),
        )
        assertEquals(2, groups.size)
        assertEquals(3, groups[0].syllables.size)
        assertEquals(1, groups[1].syllables.size)
    }

    @Test
    fun extractsMosaicPaletteSafelyForChromaticAndMonochrome() {
        val chromaPixels = IntArray(64) { if (it < 32) 0xFF7A2840.toInt() else 0xFF3E4B9E.toInt() }
        val pal = ArtworkPaletteExtractor.extractFromArgb(chromaPixels)
        assertTrue(pal.hasArtwork)
        assertFalse(pal.isMonochrome)
        assertTrue(pal.meshColors.size >= 2)

        val whitePixels = IntArray(64) { 0xFFFFFFFF.toInt() }
        val monoPal = ArtworkPaletteExtractor.extractFromArgb(whitePixels)
        assertTrue(monoPal.isMonochrome)
        assertTrue(monoPal.meshColors.size >= 2)
    }

    @Test
    fun fallsBackToPlainLyrics() {
        val parsed = LrcParser.parse("Line one\nLine two")
        assertFalse(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals(-1, LrcParser.activeLineIndex(parsed, 5_000L))
    }

    @Test
    fun formatsLosslessAndLossyBadgesAccurately() {
        val flac = Track(
            id = 1,
            uriString = "content://test/1",
            title = "Disciples",
            artist = "Tame Impala",
            album = "Currents",
            durationMs = 108_480L,
            mimeType = "audio/flac",
            sizeBytes = 20_000_000L,
            sampleRateHz = 44_100,
            bitsPerSample = 16,
            filePath = "/sdcard/Music/09 - Disciples.flac",
        )
        assertEquals("FLAC • 16-bit / 44.1 kHz", FormatBadge.formatAudioBadge(flac))
        assertEquals("1:48", FormatBadge.formatDuration(108_480L))
        assertEquals("-1:38", FormatBadge.formatRemaining(10_000L, 108_480L))

        val mp3 = flac.copy(mimeType = "audio/mpeg", bitrateBps = 320_000, bitsPerSample = 0, sampleRateHz = 44_100, filePath = "song.mp3")
        assertEquals("MP3 • 320 kbps", FormatBadge.formatAudioBadge(mp3))

        val online = flac.copy(mimeType = "audio/webm", bitrateBps = 143_000, bitsPerSample = 0, filePath = "", isOnline = true)
        assertEquals("OPUS • 143 kbps", FormatBadge.formatAudioBadge(online))
    }

    @Test
    fun queuePreviousAndRepeatBehaveCorrectly() {
        assertEquals(PreviousAction.RESTART_CURRENT, QueueLogic.onPreviousPressed(3_500L, hasPreviousItem = true))
        assertEquals(PreviousAction.SKIP_PREVIOUS, QueueLogic.onPreviousPressed(1_200L, hasPreviousItem = true))
        assertEquals(PreviousAction.RESTART_CURRENT, QueueLogic.onPreviousPressed(500L, hasPreviousItem = false))
        assertEquals(RepeatModeState.ALL, RepeatModeState.OFF.next())
        assertEquals(RepeatModeState.ONE, RepeatModeState.ALL.next())
        assertEquals(RepeatModeState.OFF, RepeatModeState.ONE.next())
    }

    @Test
    fun computesSapisidHashFormat() {
        val h = YouTubeAuthManager.sapisidHash("testsid", 1700000000L, "https://music.youtube.com")
        assertTrue(h.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals("SAPISIDHASH 1700000000_".length + 40, h.length)
    }

    @Test
    fun parsesAccountMenuAndLibraryPlaylists() {
        val accJson = """
            {"actions":[{"activeAccountHeaderRenderer":{"accountName":{"runs":[{"text":"Test User"}]},"channelHandle":{"runs":[{"text":"@test"}]}}}]}
        """.trimIndent()
        val acc = YouTubeMusicClient.parseAccountMenu(accJson)
        assertTrue(acc.signedIn)
        assertEquals("Test User", acc.name)

        val libJson = """
            {"contents":{"gridRenderer":{"items":[
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"New playlist"}]},"navigationEndpoint":{"createPlaylistEndpoint":{}}}},
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Liked Music"}]},"subtitle":{"runs":[{"text":"Auto"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLLM"}}}},
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Album"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_123"}}}},
              {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Road Trip"}]},"subtitle":{"runs":[{"text":"Playlist"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLroad123"}}}}
            ]}}}
        """.trimIndent()
        val pls = YouTubeMusicClient.parseLibraryPlaylists(libJson)
        assertEquals(2, pls.size)
        assertEquals("LM", pls[0].playlistId)
        assertEquals("PLroad123", pls[1].playlistId)
    }

    @Test
    fun picksHighestBitrateDirectAudioStream() {
        val json = """
            {"playabilityStatus":{"status":"OK"},"videoDetails":{"lengthSeconds":"203"},"streamingData":{"adaptiveFormats":[
              {"mimeType":"video/mp4; codecs=\"avc1\"","bitrate":900000,"url":"https://example.com/v"},
              {"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":129000,"url":"https://example.com/a1"},
              {"mimeType":"audio/webm; codecs=\"opus\"","bitrate":143000,"url":"https://example.com/a2"}
            ]}}
        """.trimIndent()
        val stream = YouTubeMusicClient.parseDirectAudioStream(json, "TestUA")
        assertNotNull(stream)
        assertEquals("https://example.com/a2", stream!!.url)
        assertEquals("audio/webm", stream.mimeType)
        assertEquals(143_000, stream.bitrateBps)
        assertEquals(203_000L, stream.durationMs)
    }
}
