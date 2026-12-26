package com.mochy.android

import com.mochy.android.data.FormatBadge
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.playback.PreviousAction
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            title = "Gossip",
            artist = "Tame Impala",
            album = "Currents",
            durationMs = 55_400L,
            mimeType = "audio/flac",
            sizeBytes = 10_000_000L,
            sampleRateHz = 44_100,
            bitsPerSample = 16,
            filePath = "/sdcard/Music/06 - Gossip.flac",
        )
        assertEquals("FLAC • 16-bit / 44.1 kHz", FormatBadge.formatAudioBadge(flac))
        assertEquals("0:55", FormatBadge.formatDuration(55_400L))
        assertEquals("-0:45", FormatBadge.formatRemaining(10_000L, 55_400L))

        val mp3 = flac.copy(mimeType = "audio/mpeg", bitrateBps = 320_000, bitsPerSample = 0, sampleRateHz = 44_100, filePath = "song.mp3")
        assertEquals("MP3 • 320 kbps", FormatBadge.formatAudioBadge(mp3))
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
}
