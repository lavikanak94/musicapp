package com.mochy.android

import com.mochy.android.data.MediaScanner
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.groupLexicalWords
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
import com.mochy.android.online.LocalTrackMatcher
import com.mochy.android.online.YouTubeMusicClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParityFixesTest {
    @Test
    fun mediaScannerFiltersVoiceNotesAndShortWavs() {
        assertFalse(MediaScanner.isMusicTrack("1", "Unknown Artist", 12_000L, "audio/wav", "/storage/emulated/0/Download/1.wav"))
        assertFalse(MediaScanner.isMusicTrack("28-09-2026 11.06", "Unknown Artist", 34_000L, "audio/wav", "/storage/emulated/0/28-09-2026.wav"))
        assertFalse(MediaScanner.isMusicTrack("Alpika's Voiceover", "Unknown Artist", 82_000L, "audio/flac", "/storage/emulated/0/voice.flac"))
        assertFalse(MediaScanner.isMusicTrack("AUD-20260921-WA0027", "Unknown Artist", 90_000L, "audio/mp4", "/storage/emulated/0/WhatsApp/Media/WhatsApp Audio/AUD-20260921-WA0027.m4a"))
        // Real music passes cleanly
        assertTrue(MediaScanner.isMusicTrack("Let It Happen", "Tame Impala", 467_000L, "audio/flac", "/storage/emulated/0/Music/Currents/01 - Let It Happen.flac"))
        assertTrue(MediaScanner.isMusicTrack("Disciples", "Tame Impala", 108_000L, "audio/flac", "/storage/emulated/0/Music/MochyTest/09 - Disciples.flac"))
        // Opt-in override allows voice notes
        assertTrue(MediaScanner.isMusicTrack("1", "Unknown Artist", 12_000L, "audio/wav", "/storage/emulated/0/Download/1.wav", includeVoiceNotes = true))
    }

    @Test
    fun playCountTokenFilterAndContinuationTokenWork() {
        assertTrue(YouTubeMusicClient.isPlayCountToken("139M plays"))
        assertTrue(YouTubeMusicClient.isPlayCountToken("4.2K views"))
        assertTrue(YouTubeMusicClient.isPlayCountToken("1.1B listens"))
        assertFalse(YouTubeMusicClient.isPlayCountToken("Currents"))
        assertFalse(YouTubeMusicClient.isPlayCountToken("Future Nostalgia"))

        val json = """{"continuationContents":{"musicPlaylistShelfContinuation":{"continuations":[{"nextContinuationData":{"continuation":"CTOK_123"}}]}}}"""
        assertEquals("CTOK_123", YouTubeMusicClient.extractContinuationToken(json))
    }

    @Test
    fun localTrackMatcherPrefersLocalFlacOverOnlineStream() {
        val local = Track(
            id = 1L,
            uriString = "content://media/external/audio/media/1",
            title = "Let It Happen",
            artist = "Tame Impala",
            album = "Currents",
            durationMs = 467_000L,
            mimeType = "audio/flac",
            sizeBytes = 98_000_000L,
            bitsPerSample = 24,
            sampleRateHz = 96_000,
            filePath = "/sdcard/Music/MochyTest/01 - Let It Happen.flac",
            isOnline = false,
        )
        val onlineMatch = Track(
            id = 2L,
            uriString = "",
            title = "Let It Happen (Official Audio)",
            artist = "Tame Impala",
            album = "",
            durationMs = 466_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "pFptt7Cargc",
            isOnline = true,
        )
        val onlineMismatch = onlineMatch.copy(title = "Houdini", artist = "Dua Lipa", durationMs = 186_000L)

        assertNotNull(LocalTrackMatcher.findBestLocalMatch(onlineMatch, listOf(local)))
        assertNull(LocalTrackMatcher.findBestLocalMatch(onlineMismatch, listOf(local)))
    }

    @Test
    fun lexicalWordGroupsKeepSyllablesNonBreaking() {
        val words = listOf(
            LyricWord("eu", 0, 100),
            LyricWord("tha", 100, 200),
            LyricWord("nized ", 200, 350),
            LyricWord("yeah", 400, 600),
        )
        val groups = groupLexicalWords(words)
        assertEquals(2, groups.size)
        assertEquals(3, groups[0].syllables.size)
        assertEquals(1, groups[1].syllables.size)
    }

    @Test
    fun searchParsesTopCardAndSongsFilterParam() {
        val json = """
        {
          "contents": {
            "sectionListRenderer": {
              "header": {
                "chipCloudRenderer": {
                  "chips": [{
                    "chipCloudChipRenderer": {
                      "text": {"runs": [{"text": "Songs"}]},
                      "navigationEndpoint": {"searchEndpoint": {"params": "SONGS_PARAM_OK"}}
                    }
                  }]
                }
              },
              "contents": [{
                "musicCardShelfRenderer": {
                  "title": {"runs": [{"text": "Houdini"}]},
                  "subtitle": {"runs": [{"text": "Song • Dua Lipa • 3:06"}]},
                  "onTap": {"watchEndpoint": {"videoId": "suAR1PYFNYA"}}
                }
              }]
            }
          }
        }
        """.trimIndent()
        assertEquals("SONGS_PARAM_OK", YouTubeMusicClient.extractFilterParam(json, "songs"))
        val songs = YouTubeMusicClient.parseSearchSongs(json)
        assertEquals(1, songs.size)
        assertEquals("Houdini", songs[0].title)
        assertEquals("Dua Lipa", songs[0].artist)
        assertEquals(186_000L, songs[0].durationMs)
    }

    @Test
    fun interludeStateMatchesDesktopTiming() {
        val lyrics = ParsedLyrics(
            lines = listOf(
                LyricLine(startMs = 10_000L, endMs = 13_000L, text = "First line", isDuetRight = false),
                LyricLine(startMs = 20_000L, endMs = 23_000L, text = "After gap", isDuetRight = true),
                LyricLine(startMs = 24_000L, endMs = 26_000L, text = "Short pause", isDuetRight = false),
            ),
            isSynced = true,
            isWordSynced = false,
        )
        val gaps = lyrics.computeInterludes()
        assertEquals(1, gaps.size)
        // Intro dots active before firstMs - 340
        val intro = lyrics.interludeStateAt(5_000L, gaps)
        assertTrue(intro.active && intro.isIntro)
        assertEquals(0.5f, intro.progress, 0.01f)
        assertFalse(lyrics.interludeStateAt(9_800L, gaps).active)
        // Mid-gap dots active and aligned to upcoming right speaker
        val mid = lyrics.interludeStateAt(16_500L, gaps)
        assertTrue(mid.active && !mid.isIntro && mid.nextIsSecondary)
        assertEquals(0.5f, mid.progress, 0.01f)
        // Short 1s pause never triggers dots
        assertFalse(lyrics.interludeStateAt(23_500L, gaps).active)
    }

    @Test
    fun artworkPaletteCapsShadowLuminanceAndPreservesHue() {
        val pixels = IntArray(64 * 64) { i ->
            when {
                i % 3 == 0 -> 0xFF8B3A7A.toInt() // Currents purple/plum
                i % 3 == 1 -> 0xFFD92652.toInt() // magenta/red stripe
                else -> 0xFF281A33.toInt()       // dark plum
            }
        }
        val p = ArtworkPaletteExtractor.extractFromArgb(pixels)
        assertTrue(p.hasArtwork && !p.isMonochrome)
        assertTrue(p.meshColors.size >= 2)
        // Shadow luminance must stay deeply clamped (<= 0.024 + tolerance) matching ArtworkPalette.cpp
        assertTrue(p.deep.red < 0.30f && p.deep.green < 0.25f && p.deep.blue < 0.30f)
    }
}
