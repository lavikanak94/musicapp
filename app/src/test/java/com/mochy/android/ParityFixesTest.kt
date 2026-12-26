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
import com.mochy.android.ui.components.computeLyricsTargetOffsetPx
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

    @Test
    fun automixResponseParsesPanelTracksAndExcludesSeed() {
        val json = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "musicQueueRenderer": {
                          "content": {
                            "playlistPanelRenderer": {
                              "contents": [
                                {"playlistPanelVideoRenderer": {"videoId": "SEED1", "title": {"runs": [{"text": "Levitating"}]}, "shortBylineText": {"runs": [{"text": "Dua Lipa • 3:23"}]}}},
                                {"playlistPanelVideoRenderer": {"videoId": "AM1", "title": {"runs": [{"text": "Don't Start Now"}]}, "longBylineText": {"runs": [{"text": "Dua Lipa • Future Nostalgia"}]}, "lengthText": {"runs": [{"text": "3:03"}]}, "thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/am1=w120-h120", "width": 120}]}}},
                                {"playlistPanelVideoWrapperRenderer": {"primaryRenderer": {"playlistPanelVideoRenderer": {"videoId": "AM2", "title": {"runs": [{"text": "Physical"}]}, "longBylineText": {"runs": [{"text": "Dua Lipa"}]}, "lengthText": {"runs": [{"text": "3:14"}]}}}}}
                              ]
                            }
                          }
                        }
                      }
                    }
                  }]
                }
              }
            }
          }
        }
        """.trimIndent()
        val page = YouTubeMusicClient.parseAutomixResponse("SEED1", json)
        assertEquals(2, page.tracks.size)
        assertEquals("Don't Start Now", page.tracks[0].title)
        assertEquals("Physical", page.tracks[1].title)
        assertEquals(183_000L, page.tracks[0].durationMs)
        assertEquals("https://lh3.googleusercontent.com/am1=w544-h544-l90-rj", page.tracks[0].artUrl)
    }

    @Test
    fun activeLyricAnchorsNearTopBelowHeader() {
        val offset = computeLyricsTargetOffsetPx(1800)
        assertTrue(offset in 280..360)
    }

    @Test
    fun ttmlNestedBackgroundAndDuetBeatFlatJson() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="0:10.000" end="0:13.000" ttm:agent="v1">
                  <span begin="0:10.000" end="0:10.500">My</span> <span begin="0:10.500" end="0:11.000">sugarboo</span>
                  <span ttm:role="x-bg" begin="0:11.200" end="0:12.800"><span begin="0:11.200" end="0:11.800">(I'm</span> <span begin="0:11.800" end="0:12.800">levitating)</span></span>
                </p>
                <p begin="0:14.000" end="0:16.000" ttm:agent="v2">
                  <span begin="0:14.000" end="0:14.500">Yeah</span> <span begin="0:14.500" end="0:15.200">yeah</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = com.mochy.android.lyrics.LrcParser.parseTtml(xml, "BetterLyrics • Apple")
        assertEquals(2, parsed.lines.size)
        assertEquals("My sugarboo", parsed.lines[0].text)
        assertEquals("I'm levitating", parsed.lines[0].backgroundText)
        assertEquals(2, parsed.lines[0].backgroundWords.size)
        assertFalse(parsed.lines[0].isDuetRight)
        assertTrue(parsed.lines[1].isDuetRight)
        assertEquals("Yeah yeah", parsed.lines[1].text)
        val flat = com.mochy.android.lyrics.LrcParser.parseLyricsPlusJson(
            """{"type":"Word","metadata":{"source":"Apple Music"},"lyrics":[{"time":10000,"duration":3000,"text":"My sugarboo","element":{"singer":""},"syllabus":[{"time":10000,"duration":1000,"text":"My "},{"time":11000,"duration":1000,"text":"sugarboo"}]}]}"""
        )
        assertTrue(
            com.mochy.android.lyrics.LyricsRepository.rankScore(parsed) >
                com.mochy.android.lyrics.LyricsRepository.rankScore(flat)
        )
    }

    @Test
    fun parenthesizedBackingVocalsExtractIntoSubLyrics() {
        val lpJson = """
            {
              "type": "Word",
              "metadata": {"source": "Apple Music"},
              "lyrics": [
                {
                  "time": 1000, "duration": 1500, "text": "(Ooh-woah-oh)",
                  "element": {"singer": "v1"},
                  "syllabus": [{"time": 1000, "duration": 1500, "text": "(Ooh-woah-oh)"}]
                },
                {
                  "time": 3000, "duration": 3000, "text": "Yeah, yeah, yeah (let me hear you)",
                  "element": {"singer": "v1"},
                  "syllabus": [
                    {"time": 3000, "duration": 500, "text": "Yeah, "},
                    {"time": 3500, "duration": 500, "text": "yeah, "},
                    {"time": 4000, "duration": 500, "text": "yeah "},
                    {"time": 4500, "duration": 500, "text": "(let "},
                    {"time": 5000, "duration": 500, "text": "me "},
                    {"time": 5500, "duration": 500, "text": "hear you)"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = com.mochy.android.lyrics.LrcParser.parseLyricsPlusJson(lpJson)
        assertEquals(2, parsed.lines.size)
        assertTrue(parsed.lines[0].isBackground)
        assertEquals("Ooh-woah-oh", parsed.lines[0].text)
        assertEquals("Yeah, yeah, yeah", parsed.lines[1].text)
        assertEquals("let me hear you", parsed.lines[1].backgroundText)
        assertEquals(3, parsed.lines[1].backgroundWords.size)
    }
}
