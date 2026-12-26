package com.mochy.android

import com.mochy.android.data.MediaScanner
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.groupLexicalWords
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
}
