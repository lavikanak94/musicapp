package com.mochy.android

import com.mochy.android.data.FormatBadge
import com.mochy.android.data.MediaScanner
import com.mochy.android.data.SettingsStore
import com.mochy.android.data.Track
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.lyrics.LyricDisplayEntry
import com.mochy.android.lyrics.LyricLine
import com.mochy.android.lyrics.LyricWord
import com.mochy.android.lyrics.LyricsRepository
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.WordGroup
import com.mochy.android.lyrics.buildLyricDisplayEntries
import com.mochy.android.lyrics.computeAbsoluteScrollTargetPx
import com.mochy.android.lyrics.computeFrameSnapshot
import com.mochy.android.lyrics.computeInterludes
import com.mochy.android.lyrics.computeLyricsLayoutMetrics
import com.mochy.android.lyrics.computeSyllableSweep
import com.mochy.android.lyrics.desktopLineTargetOpacity
import com.mochy.android.lyrics.hasUsableLyrics
import com.mochy.android.lyrics.interludeStateAt
import com.mochy.android.lyrics.isBackgroundRowHot
import com.mochy.android.lyrics.pairTrailingOrphanGroups
import com.mochy.android.lyrics.preventTrailingOrphanText
import com.mochy.android.lyrics.resolveActiveDisplayIndex
import com.mochy.android.lyrics.resolveScrollAnchorIndex
import com.mochy.android.lyrics.resolveStandaloneBgScaleTarget
import com.mochy.android.lyrics.shouldActivateWordSweep
import com.mochy.android.lyrics.shouldRevealBackgroundVocal
import com.mochy.android.online.LocalTrackMatcher
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.RecentResolvedUrlCache
import com.mochy.android.online.ResolvedStream
import com.mochy.android.online.StreamRecovery
import com.mochy.android.online.YouTubeAuthManager
import com.mochy.android.online.YouTubeMusicClient
import com.mochy.android.ui.ArtistNavEntry
import com.mochy.android.ui.ArtistNavStack
import com.mochy.android.ui.ArtistPageCache
import com.mochy.android.ui.ArtistRequestGuard
import com.mochy.android.playback.HeadSliceCursor
import com.mochy.android.playback.PlaybackHistoryState
import com.mochy.android.playback.PreloadTargetSelector
import com.mochy.android.playback.PreloadedHeadCache
import com.mochy.android.playback.QueueLogic
import com.mochy.android.playback.RepeatModeState
import com.mochy.android.playback.selectHttpTransportLabel
import com.mochy.android.playback.shouldActivateHttpEngine
import com.mochy.android.playback.shouldUseHttpEngine
import com.mochy.android.online.SearchCategory
import com.mochy.android.online.ResolvedVideoFormat
import com.mochy.android.online.VideoStreamSelector
import com.mochy.android.ui.SearchCacheKey
import com.mochy.android.ui.isSearchResponseCurrent
import com.mochy.android.ui.screens.computeHeroCollapseProgress
import com.mochy.android.ui.screens.computeHeroParallaxTranslationPx
import com.mochy.android.ui.screens.computeHeroRubberBandPx
import com.mochy.android.playback.StepNextResult
import com.mochy.android.playback.StepPreviousResult
import com.mochy.android.ui.shouldBlockFadedControlsInput
import com.mochy.android.ui.BackAction
import com.mochy.android.ui.BackNavSnapshot
import com.mochy.android.ui.LyricsPageState
import com.mochy.android.ui.PlaybackRecoveryController
import com.mochy.android.ui.onLyricsButtonTap
import com.mochy.android.ui.onQueueButtonTap
import com.mochy.android.ui.onTrackOrLyricsChanged
import com.mochy.android.ui.components.SyllableVisualState
import com.mochy.android.ui.components.computeAndroidTopAnchorOffsetPx
import com.mochy.android.ui.components.computeAudioLeadMs
import com.mochy.android.ui.components.computeDesktopSustainGlow
import com.mochy.android.ui.components.computeGlowScale
import com.mochy.android.ui.components.computeLyricsBottomFadeBand
import com.mochy.android.ui.components.computeSustainGate
import com.mochy.android.ui.components.computeLyricsTargetOffsetPx
import com.mochy.android.ui.components.isInControlsTouchZone
import com.mochy.android.ui.resolveBackAction
import com.mochy.android.ui.theme.ArtworkPaletteExtractor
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
        // Intro dots scale steadily over intro duration and clear BEFORE line 0 enters (firstMs - 560)
        val intro = lyrics.interludeStateAt(5_000L, gaps)
        assertTrue(intro.active && intro.isIntro)
        assertTrue(intro.progress in 0.45f..0.56f)
        assertFalse(lyrics.interludeStateAt(9_500L, gaps).active)
        // Mid-gap dots active, aligned to upcoming right speaker, and clear cleanly before next line
        val mid = lyrics.interludeStateAt(16_200L, gaps)
        assertTrue(mid.active && !mid.isIntro && mid.nextIsSecondary)
        assertTrue(mid.progress in 0.40f..0.60f)
        assertFalse(lyrics.interludeStateAt(19_500L, gaps).active)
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
    fun activeLyricAnchorsNearDesktopFocalRatio() {
        // Desktop NowPlayingView.qml keeps activeAnchorRatio = 0.34 (~34% down the lyrics viewport).
        val desktopOffset = computeLyricsTargetOffsetPx(1800)
        assertEquals(612, desktopOffset)
        // MochyAndroid anchors directly beneath the Now Playing header cover art (minimal top padding).
        assertEquals(32, computeAndroidTopAnchorOffsetPx(beforeContentPaddingPx = 32))
        assertEquals(0, computeAndroidTopAnchorOffsetPx(beforeContentPaddingPx = -10))
    }

    @Test
    fun duetAlignmentHandlesV2BeforeV1() {
        val lpJson = """
            {
              "type": "Word",
              "metadata": {"source": "Apple Music"},
              "lyrics": [
                {
                  "time": 1000, "duration": 1500, "text": "Secondary sings first",
                  "element": {"singer": "v2"},
                  "syllabus": [{"time": 1000, "duration": 1500, "text": "Secondary sings first"}]
                },
                {
                  "time": 3000, "duration": 1500, "text": "Lead sings next",
                  "element": {"singer": "v1"},
                  "syllabus": [{"time": 3000, "duration": 1500, "text": "Lead sings next"}]
                }
              ]
            }
        """.trimIndent()
        val parsed = LrcParser.parseLyricsPlusJson(lpJson)
        assertEquals(2, parsed.lines.size)
        assertTrue(parsed.lines[0].isDuetRight)
        assertFalse(parsed.lines[1].isDuetRight)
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
        val parsed = LrcParser.parseTtml(xml, "BetterLyrics • Apple")
        assertEquals(2, parsed.lines.size)
        assertEquals("My sugarboo", parsed.lines[0].text)
        assertEquals("I'm levitating", parsed.lines[0].backgroundText)
        assertEquals(2, parsed.lines[0].backgroundWords.size)
        assertFalse(parsed.lines[0].isDuetRight)
        assertTrue(parsed.lines[1].isDuetRight)
        assertEquals("Yeah yeah", parsed.lines[1].text)
        val flat = LrcParser.parseLyricsPlusJson(
            """{"type":"Word","metadata":{"source":"Apple Music"},"lyrics":[{"time":10000,"duration":3000,"text":"My sugarboo","element":{"singer":""},"syllabus":[{"time":10000,"duration":1000,"text":"My "},{"time":11000,"duration":1000,"text":"sugarboo"}]}]}"""
        )
        assertTrue(
            LyricsRepository.rankScore(parsed) >
                LyricsRepository.rankScore(flat)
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
        val parsed = LrcParser.parseLyricsPlusJson(lpJson)
        assertEquals(2, parsed.lines.size)
        assertTrue(parsed.lines[0].isBackground)
        assertEquals("Ooh-woah-oh", parsed.lines[0].text)
        assertEquals("Yeah, yeah, yeah", parsed.lines[1].text)
        assertEquals("let me hear you", parsed.lines[1].backgroundText)
        assertEquals(3, parsed.lines[1].backgroundWords.size)
    }

    @Test
    fun streamClientHeadersMatchUrlOrigin() {
        val vision = NewPipeStreamResolver.headersForUrlClient(
            "https://rr3---sn.googlevideo.com/videoplayback?c=VISIONOS&itag=139",
        )
        assertTrue(vision.userAgent.contains("RealityDevice"))
        assertEquals("", vision.origin)

        val tv = NewPipeStreamResolver.headersForUrlClient(
            "https://rr3---sn.googlevideo.com/videoplayback?c=TVHTML5&itag=251",
        )
        assertEquals(NewPipeStreamResolver.TV_SAMSUNG_UA, tv.userAgent)

        val android = NewPipeStreamResolver.headersForUrlClient(
            "https://rr3---sn.googlevideo.com/videoplayback?c=ANDROID&itag=140",
        )
        assertEquals(YouTubeMusicClient.ANDROID_PLAYER_UA, android.userAgent)
    }

    @Test
    fun streamClientMatchingIgnoresSubstringsAndHandlesCase() {
        assertTrue(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/videoplayback?c=ANDROID&itag=140"))
        assertTrue(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/videoplayback?itag=140&C=android_music"))
        assertTrue(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/videoplayback?itag=140&C=ios"))
        assertFalse(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/videoplayback?sync=ANDROID&itag=251"))
        assertFalse(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/C=IOS/videoplayback?itag=251"))
        assertFalse(NewPipeStreamResolver.isMobileSliceClient("https://rr3---sn.googlevideo.com/videoplayback?c=TVHTML5&sync=ANDROID"))
        assertEquals(
            NewPipeStreamResolver.STREAM_UA,
            NewPipeStreamResolver.headersForUrlClient("https://rr3---sn.googlevideo.com/videoplayback?sync=ANDROID&itag=251").userAgent,
        )
        assertEquals(
            YouTubeMusicClient.IOS_PLAYER_UA,
            NewPipeStreamResolver.headersForUrlClient("https://rr3---sn.googlevideo.com/videoplayback?itag=140&C=ios").userAgent,
        )
    }

    @Test
    fun desktopFrameSnapshotSupportsLeadInAwakeningAndDualActiveDuetOverlap() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="0:10.000" end="0:14.000" ttm:agent="v1">
                  <span begin="0:10.000" end="0:14.000">First line</span>
                </p>
                <p begin="0:12.500" end="0:15.500" ttm:agent="v2">
                  <span begin="0:12.500" end="0:15.500">Overlapping reply</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(ttml, "TTML")
        val gaps = parsed.computeInterludes()

        // Pre-line awakening within 200 ms before enterMs (9700 - 200 .. 9700)
        val snapAwake = parsed.computeFrameSnapshot(9600.0, "high", gaps, -1, false)
        assertFalse(snapAwake.states[0].active)
        assertTrue(snapAwake.states[0].awakening > 0.1f)

        // At 12800 ms, both overlapping duet lines stay active simultaneously,
        // and the first active line stays anchored at the top slot so both remain visible below the header.
        val snapOverlap = parsed.computeFrameSnapshot(12800.0, "high", gaps, 0, false)
        assertTrue(snapOverlap.states[0].active)
        assertTrue(snapOverlap.states[1].active)
        assertEquals(0, snapOverlap.anchorIndex)
    }

    @Test
    fun soloistMistaggedAsV2MirrorsBackLeft() {
        val lpJson = """
            {
              "type": "Word",
              "metadata": {"source": "Apple Music"},
              "lyrics": [
                {"time": 1000, "duration": 1000, "text": "Line 1", "element": {"singer": "v2"}, "syllabus": [{"time": 1000, "duration": 1000, "text": "Line 1"}]},
                {"time": 2000, "duration": 1000, "text": "Line 2", "element": {"singer": "v2"}, "syllabus": [{"time": 2000, "duration": 1000, "text": "Line 2"}]},
                {"time": 3000, "duration": 1000, "text": "Line 3", "element": {"singer": "v2"}, "syllabus": [{"time": 3000, "duration": 1000, "text": "Line 3"}]}
              ]
            }
        """.trimIndent()
        val parsed = LrcParser.parseLyricsPlusJson(lpJson)
        assertEquals(3, parsed.lines.size)
        assertTrue(parsed.lines.all { !it.isDuetRight })
    }

    @Test
    fun ttmlParsesSongwritersMultiGroupBgAndUnisonBeatsVariant() {
        val unisonTtml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <ttm:agent xml:id="v1" type="person"/>
                <ttm:agent xml:id="v2000" type="other"/>
                <iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal">
                  <songwriters><songwriter>Dua Lipa</songwriter><songwriter>Sarah Hudson</songwriter></songwriters>
                </iTunesMetadata>
              </metadata></head>
              <body><div>
                <p begin="2:38.269" end="2:41.785" ttm:agent="v2000">
                  <span begin="2:38.269" end="2:38.768">I</span> <span begin="2:38.768" end="2:40.605">need</span>
                  <span ttm:role="x-bg"><span begin="2:39.124" end="2:39.895">(C'mon!)</span> <span begin="2:40.522" end="2:41.785">(All night)</span></span>
                </p>
                <p begin="3:11.268" end="3:14.860" ttm:agent="v2000">
                  <span begin="3:11.268" end="3:11.813">You,</span> <span begin="3:12.460" end="3:13.338">moonlight</span>
                  <span ttm:role="x-bg"><span begin="3:13.044" end="3:13.561">(You</span> <span begin="3:13.561" end="3:14.860">the moonlight)</span></span>
                </p>
                <p begin="3:19.881" end="3:20.777" ttm:agent="v1">
                  <span begin="3:19.881" end="3:20.777">I'm levitating</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(unisonTtml, "Unison")
            .copy(curator = "MenCodeGhost", unisonSongId = "26473", unisonCuratorId = "MenCodeGhost")
        assertEquals("TTML", parsed.formatTag)
        assertEquals(listOf("Dua Lipa", "Sarah Hudson"), parsed.songWriters)
        assertEquals("C'mon! All night", parsed.lines[0].backgroundText)
        assertEquals("You the moonlight", parsed.lines[1].backgroundText)
        assertTrue(parsed.lines[0].isDuetRight)
        assertTrue(parsed.lines[1].isDuetRight)
        assertFalse(parsed.lines[2].isDuetRight)

        val betterVariant = LrcParser.parseTtml(
            unisonTtml.replace("v2000", "v1").replace("<songwriter>Dua Lipa</songwriter>", ""),
            "BetterLyrics • Apple",
        )
        assertTrue(
            LyricsRepository.rankScore(parsed) >
                LyricsRepository.rankScore(betterVariant),
        )
    }

    @Test
    fun directStreamParserExcludesDrcAndRanksOpusHighest() {
        val playerJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"lengthSeconds": "203"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "averageBitrate": 132000, "xtags": "drc=1", "url": "https://example.com/drc"},
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 130000, "averageBitrate": 129000, "url": "https://example.com/aac"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "averageBitrate": 135000, "url": "https://example.com/opus"}
                ]
              }
            }
        """.trimIndent()
        val streams = YouTubeMusicClient.parseDirectAudioStreams(playerJson, "UA")
        assertEquals(2, streams.size)
        assertEquals("https://example.com/opus", streams[0].url)
        assertEquals("audio/webm", streams[0].mimeType)
    }

    @Test
    fun queueReorderAdjustsCurrentIndexAndPreservesItems() {
        val tracks = (0..4).map { i ->
            Track(
                id = i.toLong() + 1L,
                uriString = "file:///music/track_$i.flac",
                title = "Track $i",
                artist = "Artist",
                album = "Album",
                durationMs = 180_000L,
                mimeType = "audio/flac",
                sizeBytes = 10_000_000L,
            )
        }
        // Moving track after current index past another upcoming track leaves currentIndex intact.
        val (q1, cur1) = QueueLogic.moveItem(tracks, currentIndex = 0, fromIndex = 1, toIndex = 3)
        assertEquals(0, cur1)
        assertEquals(listOf("Track 0", "Track 2", "Track 3", "Track 1", "Track 4"), q1.map { it.title })

        // Moving an item from after currentIndex to before currentIndex shifts currentIndex +1.
        val (q2, cur2) = QueueLogic.moveItem(tracks, currentIndex = 2, fromIndex = 4, toIndex = 1)
        assertEquals(3, cur2)
        assertEquals("Track 2", q2[cur2].title)

        // Moving current track updates currentIndex directly to target.
        val (q3, cur3) = QueueLogic.moveItem(tracks, currentIndex = 2, fromIndex = 2, toIndex = 4)
        assertEquals(4, cur3)
        assertEquals("Track 2", q3[cur3].title)
    }

    @Test
    fun backNavigationRoutesThroughOverlaysNowPlayingTabsBeforeBackground() {
        // 1. Overlays / dialogs close first
        assertEquals(
            BackAction.CLOSE_QUALITY_DIALOG,
            resolveBackAction(
                BackNavSnapshot(qualityDialogOpen = true, nowPlayingOpen = true, nowPlayingPage = "lyrics", activeTab = 1),
            ),
        )
        // 2. Now Playing Lyrics -> Now Playing Artwork -> underlying tab
        assertEquals(
            BackAction.CLOSE_NP_SUBPAGE,
            resolveBackAction(
                BackNavSnapshot(nowPlayingOpen = true, nowPlayingPage = "lyrics", activeTab = 1),
            ),
        )
        assertEquals(
            BackAction.CLOSE_NOW_PLAYING,
            resolveBackAction(
                BackNavSnapshot(nowPlayingOpen = true, nowPlayingPage = "artwork", activeTab = 1),
            ),
        )
        // 3. Playlist detail -> Search query -> non-Home tab -> Home -> background
        assertEquals(
            BackAction.CLOSE_ONLINE_PLAYLIST,
            resolveBackAction(
                BackNavSnapshot(hasOpenOnlinePlaylist = true, activeTab = 2),
            ),
        )
        assertEquals(
            BackAction.CLEAR_SEARCH_QUERY,
            resolveBackAction(
                BackNavSnapshot(activeTab = 1, searchQuery = "sao paulo"),
            ),
        )
        assertEquals(
            BackAction.SWITCH_TO_HOME,
            resolveBackAction(
                BackNavSnapshot(activeTab = 1, searchQuery = ""),
            ),
        )
        assertEquals(
            BackAction.MOVE_TO_BACKGROUND,
            resolveBackAction(
                BackNavSnapshot(activeTab = 0),
            ),
        )
    }

    @Test
    fun streamRecoveryPreservesPositionAndBlocksLowBitrateCollapse() {
        val raw = listOf(
            ResolvedStream("https://example.com/251", "audio/webm", 139_000, "UA", 302_000L),
            ResolvedStream("https://example.com/140", "audio/mp4", 129_000, "UA", 302_000L),
            ResolvedStream("https://example.com/250", "audio/webm", 52_000, "UA", 302_000L),
            ResolvedStream("https://example.com/249", "audio/webm", 35_000, "UA", 302_000L),
            ResolvedStream("https://example.com/599", "audio/mp4", 30_000, "UA", 302_000L),
        )
        // Default mode drops sub-80 kbps junk streams
        val usable = StreamRecovery.selectUsableStreams(raw, allowLowBandwidthFallback = false)
        assertEquals(listOf(139_000, 129_000), usable.map { it.bitrateBps })

        // Re-resolved recovery picks same peak codec (Opus)
        val picked = StreamRecovery.pickRecoveryStream(raw, preferredMime = "audio/webm")
        assertEquals(139_000, picked?.bitrateBps)

        // Low-only list is refused unless low-bandwidth mode is explicitly enabled
        val lowOnly = raw.filter { it.bitrateBps < 80_000 }
        assertEquals(0, StreamRecovery.selectUsableStreams(lowOnly, allowLowBandwidthFallback = false).size)
        assertEquals(3, StreamRecovery.selectUsableStreams(lowOnly, allowLowBandwidthFallback = true).size)

        // Saved pre-error position is preserved even if ExoPlayer resets currentPosition to 0 at error time
        assertEquals(
            77_400L,
            StreamRecovery.computeRecoveryPositionMs(reportedPosMs = 0L, lastValidPosMs = 77_400L, durationMs = 302_000L),
        )
        assertTrue(StreamRecovery.shouldRecoverPrematureEnd(77_400L, 302_000L, isOnline = true, retryCount = 0))
        assertFalse(StreamRecovery.shouldRecoverPrematureEnd(299_000L, 302_000L, isOnline = true, retryCount = 0))
    }

    @Test
    fun orphanGroupPairingKeepsShortTrailingWordWithPrecedingWord() {
        val groups = listOf("I ", "love ", "it ", "when ", "you ", "turn ", "me ", "on")
            .mapIndexed { idx, txt ->
                WordGroup(
                    listOf(LyricWord(txt, idx * 200L, (idx + 1) * 200L)),
                )
            }
        val clusters = pairTrailingOrphanGroups(groups)
        assertEquals(7, clusters.size)
        assertEquals("me on", clusters.last().joinToString("") { it.syllables.joinToString("") { s -> s.text } })
        assertEquals(
            "So now I gotta turn it\u00A0on",
            preventTrailingOrphanText("So now I gotta turn it on"),
        )
        assertEquals(
            "I love it when you turn me\u00A0on?",
            preventTrailingOrphanText("I love it when you turn me on?"),
        )
    }

    @Test
    fun lyricsCacheKeyUsesV5NfkdAndPreservesV4LegacyFallback() {
        val track = Track(
            id = 1001L,
            uriString = "",
            title = "São Paulo (feat. Anitta)",
            artist = "The Weeknd, Anitta",
            album = "Hurry Up Tomorrow",
            durationMs = 302_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "test_sao_paulo",
            isOnline = true,
        )
        assertEquals("v5|the weeknd|sao paulo|302", LyricsRepository.cacheKey(track))
        assertEquals("v4|the weeknd|são paulo|302", LyricsRepository.legacyCacheKey(track))
        val candidates = LyricsRepository.cacheKeyCandidates(track)
        assertTrue(candidates.contains("v5|the weeknd|sao paulo|301"))
        assertTrue(candidates.contains("v5|the weeknd|sao paulo|303"))
        assertTrue(candidates.contains("v4|the weeknd|são paulo|302"))
    }

    @Test
    fun lrclibFallbackValidatesTitleAndArtistSimilarity() {
        assertTrue(
            LyricsRepository.isLrclibCandidateMatch(
                targetTitle = "São Paulo",
                targetArtist = "The Weeknd, Anitta",
                candTitle = "Sao Paulo (Official Audio)",
                candArtist = "The Weeknd",
            ),
        )
        assertFalse(
            LyricsRepository.isLrclibCandidateMatch(
                targetTitle = "Let It Happen",
                targetArtist = "Tame Impala",
                candTitle = "Completely Different Song",
                candArtist = "Other Artist",
            ),
        )
    }

    @Test
    fun localTrackMatcherBlocksEmptyArtistShortTitleAndLongDurationDrift() {
        val localFlac = Track(
            id = 10L,
            uriString = "content://media/external/audio/media/10",
            title = "Go",
            artist = "The Chemical Brothers",
            album = "Born in the Echoes",
            durationMs = 260_000L,
            mimeType = "audio/flac",
            sizeBytes = 50_000_000L,
            bitsPerSample = 24,
            filePath = "/sdcard/Music/Go.flac",
            isOnline = false,
        )
        val noArtist = localFlac.copy(id = 11L, uriString = "", artist = "", isOnline = true)
        assertNull(LocalTrackMatcher.findBestLocalMatch(noArtist, listOf(localFlac)))

        val longLocal = localFlac.copy(title = "Golden Hour", durationMs = 200_000L)
        val shortOnline = localFlac.copy(id = 12L, uriString = "", title = "Go", artist = "The Chemical Brothers", durationMs = 200_000L, isOnline = true)
        assertNull(LocalTrackMatcher.findBestLocalMatch(shortOnline, listOf(longLocal)))

        val driftOnline = localFlac.copy(id = 13L, uriString = "", title = "Let It Happen (feat. Someone)", artist = "Tame Impala", durationMs = 466_000L, isOnline = true)
        val driftLocal = localFlac.copy(title = "Let It Happen", artist = "Tame Impala", durationMs = 460_000L)
        assertNull(LocalTrackMatcher.findBestLocalMatch(driftOnline, listOf(driftLocal)))
        assertEquals("let it happen", LocalTrackMatcher.normalize("Let It Happen (feat. Someone)"))
        assertEquals("let it happen", LocalTrackMatcher.normalize("Let It Happen [ft. Someone]"))
    }

    @Test
    fun searchRelevanceOnlyPenalizesVariantsWhenNotRequested() {
        val remixTrack = Track(
            id = 20L,
            uriString = "",
            title = "Midnight City (Remix)",
            artist = "M83",
            album = "Hurry Up",
            durationMs = 240_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "rem1",
            isOnline = true,
        )
        val studioTrack = remixTrack.copy(id = 21L, title = "Midnight City", ytVideoId = "std1")
        assertTrue(
            YouTubeMusicClient.computeSearchRelevance("midnight city", studioTrack) >
                YouTubeMusicClient.computeSearchRelevance("midnight city", remixTrack),
        )
        assertTrue(
            YouTubeMusicClient.computeSearchRelevance("midnight city remix", remixTrack) >
                YouTubeMusicClient.computeSearchRelevance("midnight city remix", studioTrack),
        )
    }

    @Test
    fun settingsAmbientMotionNormalizesCaseInsensitively() {
        assertEquals("On", SettingsStore.normalizeAmbientMotion("on"))
        assertEquals("Paused", SettingsStore.normalizeAmbientMotion("paused"))
        assertEquals("Static", SettingsStore.normalizeAmbientMotion("STATIC"))
        assertEquals("On", SettingsStore.normalizeAmbientMotion(null))
    }

    @Test
    fun controlsTouchZoneGuardsBottom28PercentAndMeasuredHeight() {
        // 1600px tall viewport with 60px nav inset -> safeBottom=1540, 28% floor=431 -> top=1109.
        assertFalse(isInControlsTouchZone(tapY = 900f, viewportHeightPx = 1600, measuredControlsHeightPx = 0, navInsetPx = 60))
        assertFalse(isInControlsTouchZone(tapY = 1108f, viewportHeightPx = 1600, measuredControlsHeightPx = 0, navInsetPx = 60))
        assertTrue(isInControlsTouchZone(tapY = 1109f, viewportHeightPx = 1600, measuredControlsHeightPx = 0, navInsetPx = 60))
        // Tapping near bottom-right above gesture bar is guarded even if controlsPanelHeightPx is 0.
        assertTrue(isInControlsTouchZone(tapY = 1480f, viewportHeightPx = 1600, measuredControlsHeightPx = 0, navInsetPx = 60))
        // When measured controls height exceeds 28% floor, the taller measured height wins.
        assertTrue(isInControlsTouchZone(tapY = 1050f, viewportHeightPx = 1600, measuredControlsHeightPx = 520, navInsetPx = 60))
        assertFalse(isInControlsTouchZone(tapY = 1019f, viewportHeightPx = 1600, measuredControlsHeightPx = 520, navInsetPx = 60))
        // Zero viewport height never crashes or falsely guards.
        assertFalse(isInControlsTouchZone(tapY = 500f, viewportHeightPx = 0, measuredControlsHeightPx = 400, navInsetPx = 0))
    }

    @Test
    fun overlappingActiveLineRetentionAndCrossFadeEliminateDeadDim() {
        val lyrics = ParsedLyrics(
            lines = listOf(
                LyricLine(startMs = 10_000L, endMs = 14_000L, text = "Line one overlaps", agent = "v1"),
                LyricLine(startMs = 12_500L, endMs = 16_000L, text = "Line two enters early", agent = "v2"),
                LyricLine(startMs = 16_100L, endMs = 18_500L, text = "Line three quick handoff", agent = "v1"),
                LyricLine(startMs = 24_000L, endMs = 26_000L, text = "After interlude", agent = "v1"),
            ),
            isSynced = true,
            isWordSynced = false,
        )
        val gaps = lyrics.computeInterludes()
        assertEquals(1, gaps.size)

        // Genuine TTML overlap: BOTH line 0 and line 1 stay solid #FFFFFF (opacity=1.0, blur=0) until line 1 ends.
        val snapDual = lyrics.computeFrameSnapshot(14_800.0, "high", gaps, 0, false)
        assertTrue(snapDual.states[0].active)
        assertTrue(snapDual.states[1].active)
        assertEquals(1.0f, snapDual.states[0].opacity, 0.001f)
        assertEquals(0f, snapDual.states[0].blurDp, 0.001f)

        // Quick handoff (line 1 -> line 2): outgoing line cross-fades instead of hard-dropping to dim instantly.
        val handoffSnap = lyrics.computeFrameSnapshot(15_900.0, "high", gaps, 1, false)
        assertTrue(handoffSnap.states[1].opacity > 0.50f)
        assertTrue(handoffSnap.states[2].active)

        // Interlude gap (>= 4500 ms) still clears active hold cleanly.
        val interludeSnap = lyrics.computeFrameSnapshot(20_500.0, "high", gaps, 2, false)
        assertFalse(interludeSnap.states[2].active)
    }

    @Test
    fun dynamicAudioLeadScalesByRouteAndClampsSafely() {
        val defaultLead = computeAudioLeadMs(framesPerBuffer = null, sampleRateHz = null)
        val btLead = computeAudioLeadMs(framesPerBuffer = 960.0, sampleRateHz = 48_000.0, isBluetoothOutput = true)
        val usbLead = computeAudioLeadMs(framesPerBuffer = 960.0, sampleRateHz = 48_000.0, isUsbOutput = true)
        assertTrue(defaultLead in 110.0..260.0)
        assertTrue(btLead > defaultLead)
        assertTrue(usbLead < defaultLead)
        assertEquals(110.0, computeAudioLeadMs(64.0, 96_000.0, isUsbOutput = true), 0.001)
        assertEquals(260.0, computeAudioLeadMs(4096.0, 44_100.0, isBluetoothOutput = true), 0.001)
    }

    @Test
    fun incomingWordSyncedLineNeverFlashesWhiteAndOutgoingHoldsUntilIgnition() {
        val lyrics = ParsedLyrics(
            lines = listOf(
                LyricLine(
                    startMs = 10_000L,
                    endMs = 12_000L,
                    text = "I love cheap thrills",
                    words = listOf(LyricWord("I ", 10_000L, 10_500L), LyricWord("love ", 10_500L, 11_000L), LyricWord("cheap thrills", 11_000L, 12_000L)),
                ),
                LyricLine(
                    startMs = 15_000L, // 3_000 ms gap (< 4_500 ms interlude threshold)
                    endMs = 18_000L,
                    text = "I don't need no money",
                    words = listOf(LyricWord("I ", 15_000L, 15_400L), LyricWord("don't ", 15_400L, 15_800L), LyricWord("need no money", 15_800L, 18_000L)),
                ),
            ),
            isSynced = true,
            isWordSynced = true,
        )
        val gaps = lyrics.computeInterludes()
        assertEquals(0, gaps.size)

        // Incoming line awakening at 14_600 ms (400 ms before word 0 ignites) stays <= 0.44f (does not flash white).
        val preWake = lyrics.computeFrameSnapshot(14_600.0, "high", gaps, 0, false)
        assertTrue(preWake.states[1].opacity <= 0.45f)
        // Outgoing line 0 stays solid #FFFFFF across the 3s gap until 15_000 ms ignition.
        assertTrue(preWake.states[0].active)
        assertEquals(1.0f, preWake.states[0].opacity, 0.001f)

        // At 14_900 ms (100 ms before word 0), outgoing line 0 is still held bright.
        val justBefore = lyrics.computeFrameSnapshot(14_900.0, "high", gaps, 0, false)
        assertTrue(justBefore.states[0].active)
        assertEquals(1.0f, justBefore.states[0].opacity, 0.001f)

        // At 15_080 ms (just after ignition), outgoing line 0 smoothly cross-fades down while line 1 is active.
        val crossFade = lyrics.computeFrameSnapshot(15_080.0, "high", gaps, 1, false)
        assertFalse(crossFade.states[0].active)
        assertTrue(crossFade.states[0].opacity > 0.70f)
        assertTrue(crossFade.states[1].active)
    }

    @Test
    fun flacStreamInfoParserExtracts24Bit96KhzAndRejectsNonFlac() {
        val header = ByteArray(26)
        header[0] = 'f'.code.toByte()
        header[1] = 'L'.code.toByte()
        header[2] = 'a'.code.toByte()
        header[3] = 'C'.code.toByte()
        header[4] = 0x00 // STREAMINFO block (type 0)
        // Encode sampleRate = 96000 (0x17700), channels = 2 (ch-1 = 1), bps = 24 (bps-1 = 23 = 0x17).
        header[18] = 0x17.toByte()
        header[19] = 0x70.toByte()
        header[20] = 0x03.toByte() // upper 4 bits 0x0 (rate), 001 (2 ch), bit 0 = 1 (top bit of 0x17)
        header[21] = 0x70.toByte() // upper 4 bits = 0x7 -> bps-1 = 0x17 = 23 -> 24-bit
        assertEquals(96_000 to 24, MediaScanner.parseFlacStreamInfo(header))
        assertNull(MediaScanner.parseFlacStreamInfo(ByteArray(26)))
    }

    @Test
    fun lyricsRepositoryDetectsCloudflareChallengeHtml() {
        assertTrue(
            LyricsRepository.isCloudflareChallenge(
                "<!DOCTYPE html><html><title>Just a moment...</title><body>cf-challenge</body></html>",
            ),
        )
        assertFalse(
            LyricsRepository.isCloudflareChallenge(
                """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="0:01.000">Hello</p></div></body></tt>""",
            ),
        )
        assertFalse(
            LyricsRepository.isCloudflareChallenge(
                """{"success":true,"data":{"lyrics":"hi"}}""",
            ),
        )
    }

    @Test
    fun ttmlFallbackRegexSkipsTranslationsRomanizationAndStripsBgParens() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="0:05.000" end="0:08.000" ttm:agent="v1">
                  <span begin="0:05.000" end="0:05.500">Hello </span><span begin="0:05.500" end="0:06.200">world</span>
                  <span ttm:role="x-bg" begin="0:06.300" end="0:07.800">(Yeah yeah)</span>
                  <span ttm:role="x-translation" begin="0:05.000" end="0:08.000">Hola mundo</span>
                  <span role="x-roman" begin="0:05.000" end="0:08.000">he-lo</span>
                </p>
                <p begin="0:08.500" end="0:10.000" ttm:role="x-translation">Should be skipped</p>
                <p begin="0:10.500" end="0:12.000" role="x-roman">Also skipped</p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtmlFallbackRegex(xml, "Unison")
        assertEquals("TTML", parsed.formatTag)
        assertEquals(1, parsed.lines.size)
        assertEquals("Hello world", parsed.lines[0].text)
        assertEquals("Yeah yeah", parsed.lines[0].backgroundText)
        assertFalse(parsed.lines[0].text.contains("Hola"))
        assertFalse(parsed.lines[0].text.contains("he-lo"))
    }

    @Test
    fun ttmlParserHandlesDoctypeAndEntitySafely() {
        val xxeXml = """
            <!DOCTYPE tt [
              <!ENTITY secret SYSTEM "file:///etc/passwd">
            ]>
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="0:01.000" end="0:03.000" ttm:agent="v1">
                  <span begin="0:01.000" end="0:02.000">Safe </span><span begin="0:02.000" end="0:03.000">&secret; line</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(xxeXml, "TTML")
        assertEquals("TTML", parsed.formatTag)
        assertEquals(1, parsed.lines.size)
        assertFalse(parsed.lines[0].text.contains("root:"))
    }

    @Test
    fun unisonEtagGatingClearingAndLruCapWork() {
        LyricsRepository.clearAllCache()
        assertEquals(
            "\"etag-1\"",
            LyricsRepository.resolveUnisonEtagForRequest("\"etag-1\"", allowConditional = true, hasUsableCachedPayload = true),
        )
        assertNull(
            LyricsRepository.resolveUnisonEtagForRequest("\"etag-1\"", allowConditional = false, hasUsableCachedPayload = true),
        )
        assertNull(
            LyricsRepository.resolveUnisonEtagForRequest("\"etag-1\"", allowConditional = true, hasUsableCachedPayload = false),
        )

        LyricsRepository.putUnisonEtag("https://unison.example/a", "\"e1\"", "v5|artist|song a|180")
        LyricsRepository.putUnisonEtag("https://unison.example/b", "\"e2\"", "v5|artist|song b|200")
        LyricsRepository.clearUnisonEtagsForKeys(listOf("v5|artist|song a|180"))
        assertNull(LyricsRepository.getUnisonEtag("https://unison.example/a"))
        assertEquals("\"e2\"", LyricsRepository.getUnisonEtag("https://unison.example/b"))

        for (i in 0 until 230) {
            LyricsRepository.putUnisonEtag("https://unison.example/u$i", "\"e$i\"", "v5|a|s$i|100")
        }
        assertTrue(LyricsRepository.unisonEtagCount() <= LyricsRepository.MAX_UNISON_ETAGS)
        LyricsRepository.clearAllCache()
        assertEquals(0, LyricsRepository.unisonEtagCount())
    }

    @Test
    fun lyricOffsetResolutionDoesNotResurrectV4AfterV5ResetToZero() {
        val candidates = listOf(
            "v5|the weeknd|sao paulo|302",
            "v5|the weeknd|sao paulo|301",
            "v5|the weeknd|sao paulo|303",
            "v4|the weeknd|são paulo|302",
        )
        // Explicit v5 row with 0L wins and stops before legacy v4 500L row.
        val afterReset = mapOf(
            "v5|the weeknd|sao paulo|302" to 0L,
            "v4|the weeknd|são paulo|302" to 500L,
        )
        assertEquals(0L, LyricsRepository.resolveSavedOffset(candidates) { afterReset[it] })

        // Missing v5 rows still migrate/fall back to legacy v4 non-zero offset.
        val legacyOnly = mapOf("v4|the weeknd|são paulo|302" to 500L)
        assertEquals(500L, LyricsRepository.resolveSavedOffset(candidates) { legacyOnly[it] })

        // Explicit v5 non-zero offset is preserved.
        val explicitV5 = mapOf(
            "v5|the weeknd|sao paulo|302" to -250L,
            "v4|the weeknd|são paulo|302" to 500L,
        )
        assertEquals(-250L, LyricsRepository.resolveSavedOffset(candidates) { explicitV5[it] })
    }

    @Test
    fun stableOnlineTrackIdIsDeterministicAndNegative() {
        val id1 = YouTubeMusicClient.stableOnlineTrackId("pFptt7Cargc")
        val id2 = YouTubeMusicClient.stableOnlineTrackId("pFptt7Cargc")
        val id3 = YouTubeMusicClient.stableOnlineTrackId("suAR1PYFNYA")
        assertEquals(id1, id2)
        assertTrue(id1 < 0L)
        assertTrue(id3 < 0L)
        assertTrue(id1 != id3)
    }

    @Test
    fun parseAccountsListExtractsDatasyncIdTokenAndDefaultsEmpty() {
        val json = """
            {
              "actions": [{
                "getMultiPageMenuAction": {
                  "menu": {
                    "multiPageMenuRenderer": {
                      "sections": [{
                        "accountSectionListRenderer": {
                          "contents": [{
                            "accountItemSectionRenderer": {
                              "contents": [
                                {
                                  "accountItem": {
                                    "accountName": {"simpleText": "Main Account"},
                                    "channelHandle": {"simpleText": "@main"},
                                    "isSelected": true,
                                    "serviceEndpoint": {
                                      "selectActiveIdentityEndpoint": {
                                        "supportedTokens": [
                                          {"pageIdToken": {"pageId": "PAGE_123"}},
                                          {"datasyncIdToken": {"datasyncIdToken": "DS_TOKEN_ABC||12345"}}
                                        ]
                                      }
                                    }
                                  }
                                },
                                {
                                  "accountItem": {
                                    "accountName": {"simpleText": "No Token Account"},
                                    "channelHandle": {"simpleText": "@notoken"},
                                    "isSelected": false,
                                    "serviceEndpoint": {
                                      "selectActiveIdentityEndpoint": {
                                        "supportedTokens": [
                                          {"accountStateToken": {"obfuscatedGaiaId": "115512381206612852791"}}
                                        ]
                                      }
                                    }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
        """.trimIndent()
        val accounts = YouTubeMusicClient.parseAccountsList(json)
        assertEquals(2, accounts.size)
        assertEquals("PAGE_123", accounts[0].pageId)
        assertEquals("DS_TOKEN_ABC||12345", accounts[0].datasyncIdToken)
        assertEquals("", accounts[1].pageId)
        assertEquals("", accounts[1].datasyncIdToken)
    }

    @Test
    fun authHeadersUseActiveAuthUserIndexAndOptionalPageId() {
        val headers0 = YouTubeAuthManager.buildAuthHeaders(
            cookieHeader = "SAPISID=abc; SID=xyz",
            sapisid = "abc",
            authUserIndex = -3,
            pageId = "",
            epochSec = 1700000000L,
        )
        assertEquals("0", headers0["X-Goog-AuthUser"])
        assertNull(headers0["X-Goog-PageId"])
        assertEquals(YouTubeAuthManager.sapisidHash("abc", 1700000000L), headers0["Authorization"])

        val headers1 = YouTubeAuthManager.buildAuthHeaders(
            cookieHeader = "SAPISID=abc; SID=xyz",
            sapisid = "abc",
            authUserIndex = 2,
            pageId = "PAGE_999",
            epochSec = 1700000000L,
        )
        assertEquals("2", headers1["X-Goog-AuthUser"])
        assertEquals("PAGE_999", headers1["X-Goog-PageId"])
        assertTrue(YouTubeAuthManager.buildAuthHeaders("", "abc", 1).isEmpty())
    }

    @Test
    fun encodeQueryParamEscapesContinuationCharacters() {
        val encoded = YouTubeMusicClient.encodeQueryParam("4qmFsgI+Abc/Def==")
        assertEquals("4qmFsgI%2BAbc%2FDef%3D%3D", encoded)
        assertFalse(encoded.contains("+"))
        assertFalse(encoded.contains("/"))
        assertFalse(encoded.contains("="))
    }

    @Test
    fun lyricsBottomFadeBandTiesToBlockedBottomPx() {
        // Fallback when controls are visible and blockedBottomPx is unset.
        assertEquals(
            0.56f to 0.69f,
            computeLyricsBottomFadeBand(
                controlsVisible = true,
                viewportHeightPx = 1400,
                navInsetPx = 60,
                blockedBottomPx = 0,
                topFeatherEnd = 0.006f,
                hiddenFadeHeightPx = 104f,
                visibleFadeHeightPx = 144f,
            ),
        )
        // Measured blockedBottomPx anchors fade end directly above controls, start ~72dp above end.
        val (visStart, visEnd) = computeLyricsBottomFadeBand(
            controlsVisible = true,
            viewportHeightPx = 1400,
            navInsetPx = 60,
            blockedBottomPx = 350,
            topFeatherEnd = 0.006f,
            hiddenFadeHeightPx = 104f,
            visibleFadeHeightPx = 140f,
        )
        assertEquals(0.75f, visEnd, 0.001f)
        assertEquals(0.65f, visStart, 0.001f)
        assertTrue(visStart < visEnd)

        // Hidden controls preserve bottom fade near safeH.
        val (hidStart, hidEnd) = computeLyricsBottomFadeBand(
            controlsVisible = false,
            viewportHeightPx = 1400,
            navInsetPx = 60,
            blockedBottomPx = 350,
            topFeatherEnd = 0.006f,
            hiddenFadeHeightPx = 104f,
            visibleFadeHeightPx = 140f,
        )
        assertTrue(hidStart in 0.78f..0.91f)
        assertTrue(hidEnd in (hidStart + 0.03f)..0.99f)
    }

    @Test
    fun webRemixPayloadIncludesOnBehalfOfUserOnlyWhenNonBlank() {
        val withoutUser = org.json.JSONObject(YouTubeMusicClient.webRemixPayload(mapOf("browseId" to "FEmusic_home"), onBehalfOfUser = "   "))
        assertFalse(withoutUser.getJSONObject("context").has("user"))

        val withUser = org.json.JSONObject(YouTubeMusicClient.webRemixPayload(mapOf("browseId" to "FEmusic_home"), onBehalfOfUser = "PAGE_42"))
        assertEquals("PAGE_42", withUser.getJSONObject("context").getJSONObject("user").getString("onBehalfOfUser"))
    }

    @Test
    fun flacStreamInfoParserRejectsTruncatedAndNonStreamInfoBlocks() {
        assertNull(MediaScanner.parseFlacStreamInfo(ByteArray(10)))
        val nonStreamInfo = ByteArray(26)
        nonStreamInfo[0] = 'f'.code.toByte()
        nonStreamInfo[1] = 'L'.code.toByte()
        nonStreamInfo[2] = 'a'.code.toByte()
        nonStreamInfo[3] = 'C'.code.toByte()
        nonStreamInfo[4] = 0x04 // VORBIS_COMMENT, not STREAMINFO (0x00)
        assertNull(MediaScanner.parseFlacStreamInfo(nonStreamInfo))
    }

    @Test
    fun queueMoveItemHandlesNoOpAndOutOfBoundsSafely() {
        val tracks = (0..2).map { i ->
            Track(
                id = i.toLong() + 1L,
                uriString = "file:///music/$i.flac",
                title = "T$i",
                artist = "A",
                album = "Al",
                durationMs = 100_000L,
                mimeType = "audio/flac",
                sizeBytes = 1_000L,
            )
        }
        assertEquals(tracks to 1, QueueLogic.moveItem(tracks, currentIndex = 1, fromIndex = 1, toIndex = 1))
        assertEquals(tracks to 1, QueueLogic.moveItem(tracks, currentIndex = 1, fromIndex = -1, toIndex = 2))
        assertEquals(tracks to 1, QueueLogic.moveItem(tracks, currentIndex = 1, fromIndex = 0, toIndex = 99))
    }

    @Test
    fun authHeadersAndOffsetBoundariesReturnSafeDefaults() {
        assertTrue(YouTubeAuthManager.buildAuthHeaders("SAPISID=abc; SID=xyz", sapisid = "", authUserIndex = 1).isEmpty())
        val candidates = listOf("v5|artist|song|180", "v4|artist|song|180")
        assertEquals(0L, LyricsRepository.resolveSavedOffset(candidates) { null })
        assertEquals(0L, LyricsRepository.resolveSavedOffset(candidates) { if (it.startsWith("v4|")) 0L else null })
    }

    @Test
    fun ttmlRemovesOrphanedClosingParensAndPreservesBalancedParens() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="0:05.000" end="0:08.000" ttm:agent="v1">
                  <span begin="0:05.000" end="0:06.000">No </span><span begin="0:06.000" end="0:07.000">lie </span><span begin="0:07.000" end="0:08.000">we never miss)</span>
                </p>
                <p begin="0:09.000" end="0:12.000" ttm:agent="v2">
                  <span begin="0:09.000" end="0:10.000">I'm </span><span begin="0:10.000" end="0:11.000">(still) </span><span begin="0:11.000" end="0:12.000">here</span>
                </p>
                <p begin="0:13.000" end="0:15.000" ttm:agent="v1">
                  <span begin="0:13.000" end="0:14.000">Bang, </span><span begin="0:14.000" end="0:15.000">bang, yo)</span>
                  <span ttm:role="x-bg"><span begin="0:14.100" end="0:14.900">(Hey!)</span></span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(xml, "TTML")
        assertEquals(3, parsed.lines.size)
        assertEquals("No lie we never miss", parsed.lines[0].text)
        assertFalse(parsed.lines[0].words.last().text.contains(")"))
        assertEquals("I'm (still) here", parsed.lines[1].text)
        assertTrue(parsed.lines[1].isDuetRight)
        assertEquals("Bang, bang, yo", parsed.lines[2].text)
        assertEquals("Hey!", parsed.lines[2].backgroundText)
        assertFalse(parsed.lines[2].backgroundText.contains("("))
        assertFalse(parsed.lines[2].backgroundText.contains(")"))
        assertEquals("No lie", LrcParser.removeUnmatchedOuterParens("No lie)"))
        assertEquals("(Ooh) yeah", LrcParser.removeUnmatchedOuterParens("(Ooh) yeah)"))
    }

    @Test
    fun ttmlStandaloneBackgroundAndNestedAdLibsStaySeparateAndClean() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head><metadata><songwriters><songwriter>Writer One</songwriter><songwriter>Writer Two</songwriter></songwriters></metadata></head>
              <body><div>
                <p begin="0:10.000" end="0:12.000" ttm:agent="v1">
                  <span begin="0:10.000" end="0:12.000">Main line</span>
                  <span ttm:role="x-bg"><span begin="0:11.000" end="0:11.800">(Woo),</span></span>
                </p>
                <p begin="0:12.500" end="0:14.000" ttm:agent="v2" ttm:role="x-bg">
                  <span begin="0:12.500" end="0:13.200">(Hey </span><span begin="0:13.200" end="0:14.000">yeah)</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LrcParser.parseTtml(xml, "TTML")
        assertEquals(2, parsed.lines.size)
        assertEquals(listOf("Writer One", "Writer Two"), parsed.songWriters)
        assertFalse(parsed.lines[0].isBackground)
        assertEquals("Woo,", parsed.lines[0].backgroundText)
        assertTrue(parsed.lines[1].isBackground)
        assertTrue(parsed.lines[1].isDuetRight)
        assertEquals("Hey yeah", parsed.lines[1].text)

        val fallback = LrcParser.parseTtmlFallbackRegex(xml, "TTML")
        assertEquals(listOf("Writer One", "Writer Two"), fallback.songWriters)
        assertEquals("TTML", fallback.formatTag)
    }

    @Test
    fun queuedRowNeverSweepsEarlyAndSwitchesCleanlyAtNextLineStartMs() {
        val lyrics = ParsedLyrics(
            lines = listOf(
                LyricLine(
                    startMs = 10_000L,
                    endMs = 14_000L,
                    text = "First line",
                    words = listOf(LyricWord("First ", 10_000L, 12_000L), LyricWord("line", 12_000L, 14_000L)),
                ),
                LyricLine(
                    startMs = 15_000L,
                    endMs = 19_000L,
                    text = "Second line",
                    words = listOf(LyricWord("Second ", 15_000L, 17_000L), LyricWord("line", 17_000L, 19_000L)),
                ),
            ),
            isSynced = true,
            isWordSynced = true,
        )
        val gaps = lyrics.computeInterludes()

        // 150 ms before line 1 starts (inside LYRIC_LINE_LEAD_IN_MS window):
        // frameSnapshot marks line 1 active early, BUT scrollAnchorIdx stays on 0 and word sweep stays OFF.
        val preMs = 14_850.0
        val preSnap = lyrics.computeFrameSnapshot(preMs, "high", gaps, 0, false)
        val preScrollAnchor = resolveScrollAnchorIndex(lyrics, preSnap.anchorIndex, preMs)
        assertEquals(0, preScrollAnchor)
        val preSweepAllowed = shouldActivateWordSweep(
            isLineActive = preSnap.states[1].active,
            anchorDist = 1 - preScrollAnchor,
            isWordSynced = lyrics.isWordSynced,
            firstWordStartMs = lyrics.lines[1].words.first().startMs,
            effectiveMs = preMs,
            isManualScroll = false,
        )
        assertFalse(preSweepAllowed)
        assertEquals(0f, computeSyllableSweep(preSweepAllowed, preMs, 14_800L, 16_000L), 0.0001f)

        // At exact nextLine.startMs (15_000 ms), scrollAnchorIdx and word sweep flip together on the same frame.
        val startMs = 15_000.0
        val startSnap = lyrics.computeFrameSnapshot(startMs, "high", gaps, preScrollAnchor, false)
        val startScrollAnchor = resolveScrollAnchorIndex(lyrics, startSnap.anchorIndex, startMs)
        assertEquals(1, startScrollAnchor)
        val startSweepAllowed = shouldActivateWordSweep(
            isLineActive = startSnap.states[1].active,
            anchorDist = 1 - startScrollAnchor,
            isWordSynced = lyrics.isWordSynced,
            firstWordStartMs = lyrics.lines[1].words.first().startMs,
            effectiveMs = startMs,
            isManualScroll = false,
        )
        assertTrue(startSweepAllowed)

        // Queued row brightness step from dist=1 to dist=2 is smooth (<= 0.10 delta) instead of a 2x jump.
        val d1 = desktopLineTargetOpacity(distance = 1, isPast = false, isBackground = false, isSynced = true)
        val d2 = desktopLineTargetOpacity(distance = 2, isPast = false, isBackground = false, isSynced = true)
        assertTrue((d1 - d2) in 0.01f..0.10f)
    }

    @Test
    fun desktopSustainGlowMatchesQmlFormulaAndBlocksQueuedAndPast() {
        // Strictly 0 on QUEUED, PAST, reduced quality, and outside mid-sweep (0.002..0.998).
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.QUEUED, 0.5f, 1200.0, true, wordText = "time"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.PAST, 0.5f, 1200.0, true, wordText = "time"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 1200.0, false, wordText = "time"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.002f, 1200.0, true, wordText = "time"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.998f, 1200.0, true, wordText = "time"), 0.0001f)

        // Short, medium, and fast polysyllabic words get strictly 0 glow.
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 150.0, true, wordText = "the"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 500.0, true, wordText = "never"), 0.0001f)
        assertEquals(0f, computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 800.0, true, wordText = "imagination"), 0.0001f)

        // Punctuation doesn't penalize pace: "stay," (800 ms, 4 letters = 200 ms/char) blooms partially.
        val stayGate = computeSustainGate(800L, "stay,")
        assertTrue("Expected partial gate for 'stay,', got $stayGate", stayGate > 0f && stayGate < 1f)
        val stayGlow = computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 800.0, true, wordText = "stay,")
        val fullPeakAt800 = 0.95f * (0.65f + 0.95f * (800f / 750f))
        assertTrue(stayGlow > 0f && stayGlow < fullPeakAt800)

        // Held note ("time", 1100 ms, 4 letters): near-zero at sweep entry, peaks at 0.5, matches Desktop peak at glowScale = 1f.
        val entry = computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.01f, 1100.0, true, wordText = "time")
        val peak = computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 1100.0, true, wordText = "time")
        val phonePeak = computeDesktopSustainGlow(SyllableVisualState.ACTIVE, 0.5f, 1100.0, true, glowScale = 0.75f, wordText = "time")
        val expectedDesktopPeak = 0.95f * (0.65f + 0.95f * (1100f / 750f))
        assertTrue("Expected near-zero entry glow, got $entry", entry in 0f..0.08f)
        assertEquals(expectedDesktopPeak, peak, 0.001f)
        assertTrue("Expected phone sustained peak < 2.0f, got $phonePeak", phonePeak > 0f && phonePeak < 2.0f)
    }

    @Test
    fun glowScaleAdaptsByWindowWidthAndPreventsPhoneSustainedClipping() {
        assertEquals(0.75f, computeGlowScale(320f), 0.0001f)
        assertEquals(0.75f, computeGlowScale(360f), 0.0001f)
        assertEquals(0.75f + 0.25f * (52f / 480f), computeGlowScale(412f), 0.0005f)
        assertEquals(0.875f, computeGlowScale(600f), 0.0001f)
        assertEquals(1.00f, computeGlowScale(840f), 0.0001f)
        assertEquals(1.00f, computeGlowScale(1200f), 0.0001f)

        val phoneScale = computeGlowScale(412f)
        val phoneSustained = computeDesktopSustainGlow(
            sweepState = SyllableVisualState.ACTIVE,
            sweep = 0.5f,
            durationMs = 2000.0,
            highQuality = true,
            glowScale = phoneScale,
            wordText = "time",
        )
        assertTrue("Expected phone sustained glow < 2.0f, got $phoneSustained", phoneSustained < 2.0f)

        val desktopSustained = computeDesktopSustainGlow(
            sweepState = SyllableVisualState.ACTIVE,
            sweep = 0.5f,
            durationMs = 2000.0,
            highQuality = true,
            glowScale = computeGlowScale(960f),
            wordText = "time",
        )
        assertEquals(0.95f * (0.65f + 0.95f * 1.85f * 1.0f), desktopSustained, 0.001f)
    }

    @Test
    fun standaloneInterludeRowsHoldActiveFocusAndAdvanceCleanlyOnExit() {
        val lyrics = ParsedLyrics(
            lines = listOf(
                LyricLine(
                    startMs = 10_000L,
                    endMs = 14_000L,
                    text = "So much for closure",
                    words = listOf(LyricWord("So ", 10_000L, 12_000L), LyricWord("closure", 12_000L, 14_000L)),
                ),
                LyricLine(
                    startMs = 25_000L, // 11s mid-song interlude gap
                    endMs = 29_000L,
                    text = "I get the message",
                    words = listOf(LyricWord("I ", 25_000L, 26_000L), LyricWord("message", 26_000L, 29_000L)),
                ),
            ),
            isSynced = true,
            isWordSynced = true,
        )
        val gaps = lyrics.computeInterludes()
        assertEquals(1, gaps.size)
        val entries = buildLyricDisplayEntries(lyrics, gaps)
        // [IntroDots, Line(0), MidInterludeDots(after=0), Line(1)]
        assertEquals(4, entries.size)
        assertTrue(entries[0] is LyricDisplayEntry.IntroDots)
        assertTrue(entries[1] is LyricDisplayEntry.Line && (entries[1] as LyricDisplayEntry.Line).lineIndex == 0)
        assertTrue(entries[2] is LyricDisplayEntry.MidInterludeDots)
        assertTrue(entries[3] is LyricDisplayEntry.Line && (entries[3] as LyricDisplayEntry.Line).lineIndex == 1)

        // During intro interlude: IntroDots (index 0) is active target.
        val introState = lyrics.interludeStateAt(4_000L, gaps)
        assertEquals(0, resolveActiveDisplayIndex(entries, -1, introState))

        // During mid-song interlude: MidInterludeDots (index 2) is active anchor,
        // previous line 0 is dimmed PAST (inactive), and upcoming line 1 stays QUEUED.
        val midMs = 18_000L
        val midState = lyrics.interludeStateAt(midMs, gaps)
        assertTrue(midState.active && !midState.isIntro)
        assertEquals(2, resolveActiveDisplayIndex(entries, 0, midState))
        val midSnap = lyrics.computeFrameSnapshot(midMs.toDouble(), "high", gaps, 0, false)
        assertFalse(midSnap.states[0].active)
        assertTrue(midSnap.states[0].opacity <= desktopLineTargetOpacity(1, isPast = true, isBackground = false, isSynced = true) + 0.001f)
        assertFalse(midSnap.states[1].active)

        // While interlude dots are collapsing (endMs - 620ms = 24_380ms): keep scroll anchored on
        // the collapsing MidInterludeDots item (index 2) so its own height collapse pulls line 1 up
        // smoothly with zero double-scroll overshoot, while line 1 remains QUEUED until startMs.
        val exitMs = 24_500L
        val exitState = lyrics.interludeStateAt(exitMs, gaps)
        assertFalse(exitState.active)
        assertEquals(2, resolveActiveDisplayIndex(entries, 0, exitState, exitingMidGapAfterLine = 0))
        val preIgniteSweep = shouldActivateWordSweep(
            isLineActive = lyrics.computeFrameSnapshot(exitMs.toDouble(), "high", gaps, 0, false).states[1].active,
            anchorDist = 0,
            isWordSynced = true,
            firstWordStartMs = 25_000L,
            effectiveMs = exitMs.toDouble(),
            isManualScroll = false,
        )
        assertFalse(preIgniteSweep)

        // Once line 1 starts (25_000ms), line 1 is both active scroll index (3) and sweeping.
        val startSnap = lyrics.computeFrameSnapshot(25_000.0, "high", gaps, 0, false)
        assertEquals(3, resolveActiveDisplayIndex(entries, 1, lyrics.interludeStateAt(25_000L, gaps)))
        assertTrue(startSnap.states[1].active)
    }

    @Test
    fun lyricsLayoutMetricsScaleMonotonicallyAcrossDevicesAndFontScales() {
        val compact = computeLyricsLayoutMetrics(360f, 640f, fontScale = 1.0f)
        val tall = computeLyricsLayoutMetrics(360f, 800f, fontScale = 1.0f)
        val std393 = computeLyricsLayoutMetrics(393f, 852f, fontScale = 1.0f)
        val std412 = computeLyricsLayoutMetrics(412f, 915f, fontScale = 1.0f)
        val large440 = computeLyricsLayoutMetrics(440f, 956f, fontScale = 1.0f)
        val tablet600 = computeLyricsLayoutMetrics(600f, 960f, fontScale = 1.0f)

        val all = listOf(compact, tall, std393, std412, large440, tablet600)
        for (m in all) {
            assertTrue(m.mainFontSp > 20f && m.mainFontSp.isFinite())
            assertTrue(m.bgFontSp in 17f..24f && m.bgFontSp < m.mainFontSp)
            assertTrue(m.mainLineHeightRatio > 1.0f)
            assertTrue(m.subLineHeightRatio > 1.0f)
            assertEquals(-0.010f, m.subLetterSpacingRatio, 0.0001f)
            assertEquals(0.84f, m.subActiveAlpha, 0.0001f)
            assertEquals(0.42f, m.subUnsungAlpha, 0.0001f)
            assertTrue(m.entrySpacingDp > 0f && m.entrySpacingDp.isFinite())
            assertTrue(m.desktopAnchorRatio in 0.25f..0.45f)
            // textWidthFraction reserves exact headroom so activeScale never overflows right edge.
            assertEquals(1.0f, m.textWidthFraction * m.activeScale, 0.001f)
        }
        // Monotonic scaling across increasing device widths/heights.
        assertTrue(compact.mainFontSp <= tall.mainFontSp)
        assertTrue(tall.mainFontSp < std393.mainFontSp)
        assertTrue(std393.mainFontSp < std412.mainFontSp)
        assertTrue(std412.mainFontSp < large440.mainFontSp)
        assertTrue(large440.mainFontSp < tablet600.mainFontSp)

        // Font scale 0.85f / 1.0f / 1.3f stays safe and finite.
        val fs085 = computeLyricsLayoutMetrics(393f, 852f, fontScale = 0.85f)
        val fs130 = computeLyricsLayoutMetrics(393f, 852f, fontScale = 1.30f)
        assertTrue(fs085.mainFontSp * 0.85f < std393.mainFontSp)
        assertTrue(fs130.mainFontSp * 1.30f > std393.mainFontSp)
        assertTrue(fs130.entrySpacingDp >= std393.entrySpacingDp)
    }

    @Test
    fun absoluteScrollTargetMathNeverDriftsOnRapidSwitchesOrSeeks() {
        val heights = listOf(120, 140, 96, 180, 110, 150) // includes a wrapped 180px row and 96px interlude
        assertEquals(0, computeAbsoluteScrollTargetPx(heights, targetIndex = 0, anchorOffsetFromTopPx = 30, maxScrollPx = 600))
        // Target index 3 = 120 + 140 + 96 = 356; minus 30px anchor = 326px regardless of prior scroll position.
        assertEquals(326, computeAbsoluteScrollTargetPx(heights, targetIndex = 3, anchorOffsetFromTopPx = 30, maxScrollPx = 600))
        // Interlude slot collapses from 96 -> 0: target shifts deterministically by exact -96px (no drift).
        val collapsed = listOf(120, 140, 0, 180, 110, 150)
        assertEquals(230, computeAbsoluteScrollTargetPx(collapsed, targetIndex = 3, anchorOffsetFromTopPx = 30, maxScrollPx = 600))
        // Bounds clamp safely.
        assertEquals(600, computeAbsoluteScrollTargetPx(heights, targetIndex = 99, anchorOffsetFromTopPx = 0, maxScrollPx = 600))
        assertEquals(0, computeAbsoluteScrollTargetPx(emptyList(), targetIndex = 3, anchorOffsetFromTopPx = 30, maxScrollPx = 600))
    }

    @Test
    fun backgroundVocalRevealWindowMatchesDesktopTiming() {
        // Window is [startMs - 260, endMs + 200] when parent line is nearby.
        assertFalse(shouldRevealBackgroundVocal(9_739.0, 10_000L, 12_000L, parentNearby = true))
        assertTrue(shouldRevealBackgroundVocal(9_740.0, 10_000L, 12_000L, parentNearby = true))
        assertTrue(shouldRevealBackgroundVocal(12_200.0, 10_000L, 12_000L, parentNearby = true))
        assertFalse(shouldRevealBackgroundVocal(12_201.0, 10_000L, 12_000L, parentNearby = true))
        assertFalse(shouldRevealBackgroundVocal(10_500.0, 10_000L, 12_000L, parentNearby = false))
    }

    @Test
    fun standaloneBgScaleTargetUnifiesCurveCorrectly() {
        // Regular line is untouched regardless of visibility.
        assertEquals(1.04f, resolveStandaloneBgScaleTarget(1.04f, isStandaloneBg = false, isSynced = true, isManualScroll = false, standaloneVisible = false), 0.0001f)
        // Standalone visible active keeps full 1.04f.
        assertEquals(1.04f, resolveStandaloneBgScaleTarget(1.04f, isStandaloneBg = true, isSynced = true, isManualScroll = false, standaloneVisible = true), 0.0001f)
        // Standalone hidden inactive scales to 0.96f * 0.95f.
        assertEquals(0.96f * 0.95f, resolveStandaloneBgScaleTarget(0.96f, isStandaloneBg = true, isSynced = true, isManualScroll = false, standaloneVisible = false), 0.0001f)
        // Unsynced and manual scroll keep baseScale untouched.
        assertEquals(0.96f, resolveStandaloneBgScaleTarget(0.96f, isStandaloneBg = true, isSynced = false, isManualScroll = false, standaloneVisible = false), 0.0001f)
        assertEquals(0.96f, resolveStandaloneBgScaleTarget(0.96f, isStandaloneBg = true, isSynced = true, isManualScroll = true, standaloneVisible = false), 0.0001f)
    }

    @Test
    fun backgroundRowHotWindowMatchesDesktopGating() {
        // [min(lineStart, bgStart) - 600, max(safeLineEnd, safeBgEnd) + 800]
        assertFalse(isBackgroundRowHot(9_399.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        assertTrue(isBackgroundRowHot(9_400.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        assertTrue(isBackgroundRowHot(11_000.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        // Linger (end + 200) and exit (end + 580) stay hot.
        assertTrue(isBackgroundRowHot(12_700.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        assertTrue(isBackgroundRowHot(13_080.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        // Boundary end + 800 inclusive, end + 801 false.
        assertTrue(isBackgroundRowHot(13_300.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        assertFalse(isBackgroundRowHot(13_301.0, 10_000L, 12_000L, bgStartMs = 10_200L, bgEndMs = 12_500L))
        // lineEndMs <= lineStartMs falls back to lineStartMs + 4000 ms.
        assertTrue(isBackgroundRowHot(14_800.0, 10_000L, 10_000L, bgStartMs = 10_000L, bgEndMs = 10_000L))
        assertFalse(isBackgroundRowHot(14_801.0, 10_000L, 10_000L, bgStartMs = 10_000L, bgEndMs = 10_000L))
    }

    @Test
    fun streamRecoveryFailFastAndTransientBackoffWorkCleanly() {
        assertTrue(StreamRecovery.shouldFailFastOnHttpStatus(403))
        assertTrue(StreamRecovery.shouldFailFastOnHttpStatus(404))
        assertTrue(StreamRecovery.shouldFailFastOnHttpStatus(410))
        assertFalse(StreamRecovery.shouldFailFastOnHttpStatus(500))
        assertFalse(StreamRecovery.shouldFailFastOnHttpStatus(503))
        assertFalse(StreamRecovery.shouldFailFastOnHttpStatus(200))

        assertEquals(400L, StreamRecovery.transientRetryDelayMs(1))
        assertEquals(1_000L, StreamRecovery.transientRetryDelayMs(2))
        assertEquals(-1L, StreamRecovery.transientRetryDelayMs(3))
    }

    @Test
    fun hasUsableLyricsRejectsNullBlankAndEmptyLines() {
        assertFalse(hasUsableLyrics(null))
        assertFalse(hasUsableLyrics(ParsedLyrics(emptyList(), isSynced = false, isWordSynced = false)))
        assertFalse(hasUsableLyrics(ParsedLyrics(listOf(LyricLine(0L, text = "null")), isSynced = false, isWordSynced = false)))
        assertFalse(hasUsableLyrics(ParsedLyrics(listOf(LyricLine(0L, text = "  NULL  ")), isSynced = false, isWordSynced = false)))
        assertFalse(hasUsableLyrics(ParsedLyrics(listOf(LyricLine(0L, text = "   ")), isSynced = false, isWordSynced = false)))
        assertTrue(LrcParser.parse("null").lines.isEmpty())
        assertTrue(LrcParser.parse("  NULL\n   ").lines.isEmpty())
        assertTrue(hasUsableLyrics(ParsedLyrics(listOf(LyricLine(0L, text = "Hello world")), isSynced = false, isWordSynced = false)))
        assertTrue(hasUsableLyrics(ParsedLyrics(listOf(LyricLine(0L, text = "null", backgroundText = "Ooh")), isSynced = false, isWordSynced = false)))
    }

    @Test
    fun lyricsArmedStateTransitionsCoverAllCases() {
        // 1) No-lyrics track, armed OFF -> tap Lyrics -> armed ON, stays Artwork.
        assertEquals(
            LyricsPageState(page = "artwork", lyricsArmed = true),
            onLyricsButtonTap(currentPage = "artwork", lyricsArmed = false, hasUsableLyrics = false, isLoading = false),
        )
        // 2) No-lyrics track, armed ON -> tap Lyrics -> armed OFF, stays Artwork.
        assertEquals(
            LyricsPageState(page = "artwork", lyricsArmed = false),
            onLyricsButtonTap(currentPage = "artwork", lyricsArmed = true, hasUsableLyrics = false, isLoading = false),
        )
        // 3) No-lyrics track, armed ON -> track changes to lyrics track -> auto-opens Lyrics.
        assertEquals(
            "lyrics",
            onTrackOrLyricsChanged(currentPage = "artwork", lyricsArmed = true, hasUsableLyrics = true, isLoading = false),
        )
        // 4) No-lyrics track, armed OFF -> track changes to lyrics track -> stays Artwork.
        assertEquals(
            "artwork",
            onTrackOrLyricsChanged(currentPage = "artwork", lyricsArmed = false, hasUsableLyrics = true, isLoading = false),
        )
        // 5) Lyrics track, armed ON, on Lyrics -> track changes to no-lyrics track -> returns to Artwork (armed stays ON).
        assertEquals(
            "artwork",
            onTrackOrLyricsChanged(currentPage = "lyrics", lyricsArmed = true, hasUsableLyrics = false, isLoading = false),
        )
        // 6) Queue open, armed ON -> track changes to lyrics track AND no-lyrics track -> stays Queue both times.
        assertEquals(
            "queue",
            onTrackOrLyricsChanged(currentPage = "queue", lyricsArmed = true, hasUsableLyrics = true, isLoading = false),
        )
        assertEquals(
            "queue",
            onTrackOrLyricsChanged(currentPage = "queue", lyricsArmed = true, hasUsableLyrics = false, isLoading = false),
        )
        // 7) Queue open, no-lyrics track -> tap Lyrics -> toggles armed ON/OFF, stays Queue.
        assertEquals(
            LyricsPageState(page = "queue", lyricsArmed = true),
            onLyricsButtonTap(currentPage = "queue", lyricsArmed = false, hasUsableLyrics = false, isLoading = false),
        )
        assertEquals(
            LyricsPageState(page = "queue", lyricsArmed = false),
            onLyricsButtonTap(currentPage = "queue", lyricsArmed = true, hasUsableLyrics = false, isLoading = false),
        )
        // 8) Leaving Queue when armed ON + lyrics track -> Lyrics; no-lyrics track -> Artwork (armed intact).
        assertEquals(
            LyricsPageState(page = "lyrics", lyricsArmed = true),
            onQueueButtonTap(currentPage = "queue", lyricsArmed = true, hasUsableLyrics = true),
        )
        assertEquals(
            LyricsPageState(page = "artwork", lyricsArmed = true),
            onQueueButtonTap(currentPage = "queue", lyricsArmed = true, hasUsableLyrics = false),
        )
        // 10) Normal lyrics -> lyrics skip while isLoading == true -> stays on Lyrics (no flash to Artwork).
        assertEquals(
            "lyrics",
            onTrackOrLyricsChanged(currentPage = "lyrics", lyricsArmed = true, hasUsableLyrics = false, isLoading = true),
        )
        // Also: Artwork stays Artwork while loading (no blank flash), and exiting Lyrics disarms.
        assertEquals(
            "artwork",
            onTrackOrLyricsChanged(currentPage = "artwork", lyricsArmed = true, hasUsableLyrics = false, isLoading = true),
        )
        assertEquals(
            LyricsPageState(page = "artwork", lyricsArmed = false),
            onLyricsButtonTap(currentPage = "lyrics", lyricsArmed = true, hasUsableLyrics = true, isLoading = false),
        )
    }

    private fun testTrack(n: Int, online: Boolean = true): Track = Track(
        id = n.toLong(),
        uriString = if (online) "" else "content://media/external/audio/media/$n",
        title = "Track $n",
        artist = "Artist $n",
        album = "Album",
        durationMs = 180_000L,
        mimeType = if (online) "audio/webm" else "audio/flac",
        sizeBytes = 0L,
        ytVideoId = if (online) "vid_$n" else "",
        isOnline = online,
    )

    @Test
    fun previousHistoryStepsBackAcrossTenTrackAutomixSequence() {
        val tracks = (1..10).map { testTrack(it, online = true) }
        var state = PlaybackHistoryState(currentTrack = tracks.first())
        for (i in 1 until tracks.size) {
            val res = QueueLogic.stepNext(state, automixFallback = tracks[i]) as StepNextResult.PlayTrack
            state = res.state
            assertTrue(res.usedAutomixFallback)
        }
        assertEquals("Track 10", state.currentTrack!!.title)
        assertEquals(9, state.playedHistory.size)

        // Walk back 10 -> 9 -> 8 -> ... -> 1
        for (expected in 9 downTo 1) {
            val res = QueueLogic.stepPrevious(state, positionMs = 1_000L) as StepPreviousResult.PlayTrack
            state = res.state
            assertEquals("Track $expected", res.target.title)
            assertEquals("Track $expected", state.currentTrack!!.title)
        }
        assertTrue(state.playedHistory.isEmpty())
        assertEquals((2..10).map { "Track $it" }, state.upcomingQueue.map { it.title })
    }

    @Test
    fun previousRestartRuleRespectsThreeSecondThreshold() {
        val t9 = testTrack(9)
        val t10 = testTrack(10)
        val state = PlaybackHistoryState(currentTrack = t10, playedHistory = listOf(t9))

        assertTrue(QueueLogic.stepPrevious(state, positionMs = 5_000L) is StepPreviousResult.RestartCurrent)
        assertTrue(QueueLogic.stepPrevious(state, positionMs = 3_001L) is StepPreviousResult.RestartCurrent)
        // At <= 3000 ms, steps back to Track 9
        val atExact = QueueLogic.stepPrevious(state, positionMs = 3_000L) as StepPreviousResult.PlayTrack
        assertEquals("Track 9", atExact.target.title)
        val atLow = QueueLogic.stepPrevious(state, positionMs = 1_500L) as StepPreviousResult.PlayTrack
        assertEquals("Track 9", atLow.target.title)
        assertEquals(listOf("Track 10"), atLow.state.upcomingQueue.map { it.title })
    }

    @Test
    fun steppingBackPreservesExactForwardOrderWithoutAutomixOverwrite() {
        val t8 = testTrack(8)
        val t9 = testTrack(9)
        val t10 = testTrack(10)
        val automixNoise = testTrack(99)
        var state = PlaybackHistoryState(currentTrack = t10, playedHistory = listOf(t8, t9))

        // 10 -> 9 -> 8
        state = (QueueLogic.stepPrevious(state, 500L) as StepPreviousResult.PlayTrack).state
        assertEquals("Track 9", state.currentTrack!!.title)
        state = (QueueLogic.stepPrevious(state, 500L) as StepPreviousResult.PlayTrack).state
        assertEquals("Track 8", state.currentTrack!!.title)
        assertEquals(listOf("Track 9", "Track 10"), state.upcomingQueue.map { it.title })

        // Next walks right back 8 -> 9 -> 10, ignoring automixNoise while upcomingQueue is non-empty.
        val next1 = QueueLogic.stepNext(state, automixFallback = automixNoise) as StepNextResult.PlayTrack
        assertFalse(next1.usedAutomixFallback)
        assertEquals("Track 9", next1.target.title)
        val next2 = QueueLogic.stepNext(next1.state, automixFallback = automixNoise) as StepNextResult.PlayTrack
        assertFalse(next2.usedAutomixFallback)
        assertEquals("Track 10", next2.target.title)
        assertTrue(next2.state.upcomingQueue.isEmpty())

        // Only once upcomingQueue is exhausted does Automix advance.
        val next3 = QueueLogic.stepNext(next2.state, automixFallback = automixNoise) as StepNextResult.PlayTrack
        assertTrue(next3.usedAutomixFallback)
        assertEquals("Track 99", next3.target.title)
    }

    @Test
    fun repeatedPrevNextBounceCreatesZeroDuplicates() {
        val t1 = testTrack(1)
        val t2 = testTrack(2)
        val t3 = testTrack(3)
        var state = PlaybackHistoryState(currentTrack = t3, playedHistory = listOf(t1, t2))
        repeat(6) {
            state = (QueueLogic.stepPrevious(state, 200L) as StepPreviousResult.PlayTrack).state
            assertEquals("Track 2", state.currentTrack!!.title)
            assertEquals(listOf("Track 1"), state.playedHistory.map { it.title })
            assertEquals(listOf("Track 3"), state.upcomingQueue.map { it.title })
            state = (QueueLogic.stepNext(state, automixFallback = testTrack(50)) as StepNextResult.PlayTrack).state
            assertEquals("Track 3", state.currentTrack!!.title)
            assertEquals(listOf("Track 1", "Track 2"), state.playedHistory.map { it.title })
            assertTrue(state.upcomingQueue.isEmpty())
        }
    }

    @Test
    fun previousOnEmptyHistoryRestartsSafely() {
        val state = PlaybackHistoryState(currentTrack = testTrack(1), playedHistory = emptyList())
        assertTrue(QueueLogic.stepPrevious(state, positionMs = 500L) is StepPreviousResult.RestartCurrent)
    }

    @Test
    fun manualStartPushesPreviousAndDedupsConsecutiveTracks() {
        val t1 = testTrack(1)
        val t2 = testTrack(2)
        val h1 = QueueLogic.onStartManualTrack(emptyList(), previousCurrent = t1, newTrack = t2)
        assertEquals(listOf("Track 1"), h1.map { it.title })
        // Restarting the same track does not push duplicate
        val h2 = QueueLogic.onStartManualTrack(h1, previousCurrent = t2, newTrack = t2)
        assertEquals(listOf("Track 1"), h2.map { it.title })
        // Pushing outgoing duplicate does not duplicate tail
        val h3 = QueueLogic.pushHistory(h1, t1)
        assertEquals(listOf("Track 1"), h3.map { it.title })
    }

    @Test
    fun historyCapRetainsNewestHundredAndEvictsOldest() {
        var history = emptyList<Track>()
        for (i in 1..120) {
            history = QueueLogic.pushHistory(history, testTrack(i))
        }
        assertEquals(QueueLogic.MAX_PLAYED_HISTORY, history.size)
        assertEquals("Track 21", history.first().title)
        assertEquals("Track 120", history.last().title)
    }

    @Test
    fun uiQueueAndIndexOmitsDuplicateCurrentAndExposesUpcoming() {
        val t8 = testTrack(8)
        val t9 = testTrack(9)
        val t10 = testTrack(10)
        val (uiQ, uiIdx) = QueueLogic.toUiQueueAndIndex(t8, listOf(t9, t10))
        assertEquals(0, uiIdx)
        assertEquals(listOf("Track 8", "Track 9", "Track 10"), uiQ.map { it.title })
        assertEquals(listOf("Track 9", "Track 10"), uiQ.drop(uiIdx + 1).map { it.title })
    }

    @Test
    fun enqueueUpNextFifoPreservesOrderStrictlyBeforeAutomix() {
        val t4 = testTrack(4)
        val a = testTrack(101)
        val b = testTrack(102)
        val m1 = testTrack(201)
        val m2 = testTrack(202)
        val up1 = QueueLogic.enqueueUpNextFifo(t4, emptyList(), a)
        assertEquals(listOf("Track 101"), up1.map { it.title })
        val up2 = QueueLogic.enqueueUpNextFifo(t4, up1, b)
        assertEquals(listOf("Track 101", "Track 102"), up2.map { it.title })

        // Playing forward drains A -> B before Automix M1 -> M2.
        var state = PlaybackHistoryState(currentTrack = t4, playedHistory = emptyList(), upcomingQueue = up2)
        val n1 = QueueLogic.stepNext(state, automixFallback = m1) as StepNextResult.PlayTrack
        assertFalse(n1.usedAutomixFallback)
        assertEquals("Track 101", n1.target.title)
        val n2 = QueueLogic.stepNext(n1.state, automixFallback = m1) as StepNextResult.PlayTrack
        assertFalse(n2.usedAutomixFallback)
        assertEquals("Track 102", n2.target.title)
        val n3 = QueueLogic.stepNext(n2.state, automixFallback = m1) as StepNextResult.PlayTrack
        assertTrue(n3.usedAutomixFallback)
        assertEquals("Track 201", n3.target.title)
        assertEquals(listOf("Track 4", "Track 101", "Track 102"), n3.state.playedHistory.map { it.title })
        // Check M2 follows if passed after M1
        val n4 = QueueLogic.stepNext(n3.state, automixFallback = m2) as StepNextResult.PlayTrack
        assertEquals("Track 202", n4.target.title)
    }

    @Test
    fun singleTimelineRoundTripPreservesOrderBackAndForward() {
        val t1 = testTrack(1); val t2 = testTrack(2); val t3 = testTrack(3); val t4 = testTrack(4)
        val a = testTrack(101); val b = testTrack(102); val m1 = testTrack(201)
        var state = PlaybackHistoryState(currentTrack = m1, playedHistory = listOf(t1, t2, t3, t4, a, b))
        val backExpected = listOf("Track 102", "Track 101", "Track 4", "Track 3", "Track 2", "Track 1")
        for (expected in backExpected) {
            state = (QueueLogic.stepPrevious(state, 500L) as StepPreviousResult.PlayTrack).state
            assertEquals(expected, state.currentTrack!!.title)
        }
        assertTrue(state.playedHistory.isEmpty())
        val fwdExpected = listOf("Track 2", "Track 3", "Track 4", "Track 101", "Track 102", "Track 201")
        for (expected in fwdExpected) {
            val res = QueueLogic.stepNext(state, automixFallback = testTrack(999)) as StepNextResult.PlayTrack
            assertFalse(res.usedAutomixFallback)
            state = res.state
            assertEquals(expected, state.currentTrack!!.title)
        }
        assertTrue(state.upcomingQueue.isEmpty())
    }

    @Test
    fun enqueueAfterSteppingBackAppendsAfterSteppedBackTracks() {
        val t8 = testTrack(8); val t9 = testTrack(9); val t10 = testTrack(10); val a = testTrack(101)
        val upcoming = QueueLogic.enqueueUpNextFifo(t8, listOf(t9, t10), a)
        assertEquals(listOf("Track 9", "Track 10", "Track 101"), upcoming.map { it.title })
    }

    @Test
    fun jumpToHistoryShiftsIntermediateTracksAndCurrentAheadOfUpNext() {
        val t1 = testTrack(1); val t2 = testTrack(2); val t3 = testTrack(3); val t4 = testTrack(4)
        val a = testTrack(101); val b = testTrack(102)
        val state = PlaybackHistoryState(
            currentTrack = t4,
            playedHistory = listOf(t1, t2, t3),
            upcomingQueue = listOf(a, b),
        )
        val jumped = QueueLogic.jumpToHistoryIndex(state, historyIndex = 1)!!
        assertEquals("Track 2", jumped.target.title)
        assertEquals(listOf("Track 1"), jumped.state.playedHistory.map { it.title })
        assertEquals(listOf("Track 3", "Track 4", "Track 101", "Track 102"), jumped.state.upcomingQueue.map { it.title })
        // Out of bounds returns null safely
        assertNull(QueueLogic.jumpToHistoryIndex(state, historyIndex = 5))
    }

    @Test
    fun duplicateConsecutiveEnqueueAndHistoryCapKeepUpcomingIntact() {
        val t4 = testTrack(4)
        val a = testTrack(101)
        val up1 = QueueLogic.enqueueUpNextFifo(t4, emptyList(), a)
        val upDup = QueueLogic.enqueueUpNextFifo(t4, up1, a)
        assertEquals(listOf("Track 101"), upDup.map { it.title })
        // Also adding current track when upcoming is empty is guarded
        assertTrue(QueueLogic.enqueueUpNextFifo(t4, emptyList(), t4).isEmpty())

        // Capping history at 100 never drops upcoming Up Next tracks
        val bigHistory = (1..120).map { testTrack(it) }
        val state = PlaybackHistoryState(currentTrack = testTrack(121), playedHistory = bigHistory, upcomingQueue = up1)
        val jumped = QueueLogic.jumpToHistoryIndex(state, historyIndex = 119)!!
        assertEquals(QueueLogic.MAX_PLAYED_HISTORY, jumped.state.playedHistory.size)
        assertEquals(listOf("Track 121", "Track 101"), jumped.state.upcomingQueue.map { it.title })
    }

    @Test
    fun streamBitratePreservationAndChunkSliceMathWork() {
        // Prefer positive averageBitrate over peak bitrate
        assertEquals(138_000, StreamRecovery.resolveStreamBitrateBps(averageBitrateBps = 138_000, peakBitrateBps = 160_000))
        assertEquals(160_000, StreamRecovery.resolveStreamBitrateBps(averageBitrateBps = 0, peakBitrateBps = 160_000))
        assertEquals(0, StreamRecovery.resolveStreamBitrateBps(averageBitrateBps = 0, peakBitrateBps = 0))

        // Do not let container peak Format.bitrate clobber known VBR averageBitrate (138 -> 160 bug)
        assertEquals(138_000, StreamRecovery.shouldOverwriteBitrateBps(currentBps = 138_000, trackFormatAvgBps = -1, trackFormatPeakBps = 160_000))
        assertEquals(131_000, StreamRecovery.shouldOverwriteBitrateBps(currentBps = 138_000, trackFormatAvgBps = 131_000, trackFormatPeakBps = 160_000))
        assertEquals(160_000, StreamRecovery.shouldOverwriteBitrateBps(currentBps = 0, trackFormatAvgBps = -1, trackFormatPeakBps = 160_000))

        // Bounded chunk slice length math
        assertEquals(524_288L, StreamRecovery.computeChunkSliceLength(curPos = 0L, endPos = 2_500_000L, maxChunkBytes = 524_288L))
        assertEquals(100_000L, StreamRecovery.computeChunkSliceLength(curPos = 2_400_000L, endPos = 2_500_000L, maxChunkBytes = 524_288L))
        assertEquals(0L, StreamRecovery.computeChunkSliceLength(curPos = 2_500_000L, endPos = 2_500_000L, maxChunkBytes = 524_288L))
        assertEquals(1_048_576L, StreamRecovery.computeChunkSliceLength(curPos = 0L, endPos = -1L, maxChunkBytes = 1_048_576L))

        // Spinner stays visible until ExoPlayer actually hits STATE_READY
        assertFalse(StreamRecovery.shouldClearResolvingOnReady(awaitingReady = true, isStateReady = false))
        assertFalse(StreamRecovery.shouldClearResolvingOnReady(awaitingReady = false, isStateReady = true))
        assertTrue(StreamRecovery.shouldClearResolvingOnReady(awaitingReady = true, isStateReady = true))
    }

    @Test
    fun pastOneMibProbeRejectsAndroidCutoffAndSkipsShortTracks() {
        // 1) Candidate returning 206 at byte 0 and 403 at byte 1,048,576 (ANDROID on yV_76cm2BWU) must be rejected.
        assertFalse(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = 403))
        assertFalse(StreamRecovery.isProbeRangePlayable(byte0Code = 200, pastThresholdCode = 403))
        assertFalse(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = 200))
        assertFalse(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = 416))
        assertFalse(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = -1))
        assertTrue(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = 206))
        assertTrue(StreamRecovery.isProbeRangePlayable(byte0Code = 200, pastThresholdCode = 206))
        assertTrue(StreamRecovery.isProbeRangePlayable(byte0Code = 206, pastThresholdCode = null))

        // 2) Short tracks (clen <= 1,048,576) skip the past-1-MiB probe cleanly (no invalid 416 range).
        assertNull(StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = -1L))
        assertNull(StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 928_496L))
        assertNull(StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 1_048_576L))
        assertEquals(
            "bytes=1048576-1048576",
            StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 1_048_577L),
        )
        assertEquals(
            2_376_013L,
            StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?itag=251&clen=2376013&c=ANDROID"),
        )
        assertEquals(-1L, StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?itag=251"))

        // 3) Transient 403 retry policy retries at most once (bounded) and falls back cleanly afterward.
        assertTrue(StreamRecovery.shouldRetryTransientProbe403(attempt = 0, probeCodes = listOf(403, 403)))
        assertFalse(StreamRecovery.shouldRetryTransientProbe403(attempt = 1, probeCodes = listOf(403, 403)))
        assertFalse(StreamRecovery.shouldRetryTransientProbe403(attempt = 0, probeCodes = listOf(404, -1)))
        assertFalse(StreamRecovery.shouldRetryTransientProbe403(attempt = 0, probeCodes = emptyList()))
    }

    @Test
    fun shortCircuitCandidateProbingStopsOnFirstVerifiedOrFirst403() {
        // Top candidate (itag=251) passes -> stops immediately after probing only 1 candidate.
        assertEquals(0 to 1, StreamRecovery.selectFirstVerifiedIndex(listOf(206, 206, 206), failFastFirst403 = true))
        // Top candidate fails with non-403 (e.g. 404) -> falls through to second candidate and stops at index 1.
        assertEquals(1 to 2, StreamRecovery.selectFirstVerifiedIndex(listOf(404, 206, 206), failFastFirst403 = true))
        // Top candidate returns 403 on NewPipe -> fail fast immediately (1 probed) for bounded retry.
        assertEquals(-1 to 1, StreamRecovery.selectFirstVerifiedIndex(listOf(403, 403, 403), failFastFirst403 = true))
        // Without failFastFirst403 (TVHTML5), continues probing remaining candidates.
        assertEquals(1 to 2, StreamRecovery.selectFirstVerifiedIndex(listOf(403, 206, 206), failFastFirst403 = false))
    }

    @Test
    fun directPlayerParsingSorts251Before250Before140SkipsCipherAndExtractsVisitorDataAndCpn() {
        val sampleJson = """
            {
              "responseContext": { "visitorData": "Cgt0ZXN0VmlzaXRvckRhdGE%3D" },
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "152" },
              "streamingData": {
                "adaptiveFormats": [
                  { "itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "averageBitrate": 129000, "url": "https://rr1.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2461555" },
                  { "itag": 250, "mimeType": "audio/webm; codecs=\"opus\"", "averageBitrate": 70000, "url": "https://rr1.googlevideo.com/videoplayback?itag=250&c=VISIONOS&clen=1323945" },
                  { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "averageBitrate": 160000, "signatureCipher": "s=abc&url=https://rr1.googlevideo.com/cipher" },
                  { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "averageBitrate": 138000, "url": "https://rr1.googlevideo.com/videoplayback?itag=251&c=VISIONOS&clen=2637425" }
                ]
              }
            }
        """.trimIndent()
        val parsed = YouTubeMusicClient.parseDirectAudioStreams(sampleJson, YouTubeMusicClient.VISIONOS_PLAYER_UA)
        assertEquals(listOf(251, 250, 140), parsed.map { it.itag })
        assertEquals(138_000, parsed[0].bitrateBps)
        assertEquals("Cgt0ZXN0VmlzaXRvckRhdGE%3D", YouTubeMusicClient.extractVisitorData(sampleJson))

        val cpn = YouTubeMusicClient.generateCpn(16)
        assertEquals(16, cpn.length)
        assertTrue(cpn.all { it.isLetterOrDigit() })
    }

    @Test
    fun proactiveConcurrent403RecoveryEnforcesGenerationUrlAndClientLoopGuard() {
        val url = "https://rr1.googlevideo.com/videoplayback?itag=251&c=VISIONOS&clen=2637425"
        // Active generation + matching URL + 403 + not swapped yet -> triggers once.
        assertTrue(
            StreamRecovery.shouldTriggerProactive403Recovery(
                activeGeneration = 5L,
                probeGeneration = 5L,
                activeUrl = url,
                probeUrl = url,
                httpCode = 403,
                clientKey = "VISIONOS",
                alreadySwappedClients = emptySet(),
            ),
        )
        // Stale generation -> ignored.
        assertFalse(
            StreamRecovery.shouldTriggerProactive403Recovery(
                activeGeneration = 6L,
                probeGeneration = 5L,
                activeUrl = url,
                probeUrl = url,
                httpCode = 403,
                clientKey = "VISIONOS",
                alreadySwappedClients = emptySet(),
            ),
        )
        // Already swapped client -> blocked from looping.
        assertFalse(
            StreamRecovery.shouldTriggerProactive403Recovery(
                activeGeneration = 5L,
                probeGeneration = 5L,
                activeUrl = url,
                probeUrl = url,
                httpCode = 403,
                clientKey = "visionos",
                alreadySwappedClients = setOf("VISIONOS"),
            ),
        )
        // URL mismatch -> ignored.
        assertFalse(
            StreamRecovery.shouldTriggerProactive403Recovery(
                activeGeneration = 5L,
                probeGeneration = 5L,
                activeUrl = "$url&other=1",
                probeUrl = url,
                httpCode = 403,
                clientKey = "VISIONOS",
                alreadySwappedClients = emptySet(),
            ),
        )
        // 206 -> no-op.
        assertFalse(
            StreamRecovery.shouldTriggerProactive403Recovery(
                activeGeneration = 5L,
                probeGeneration = 5L,
                activeUrl = url,
                probeUrl = url,
                httpCode = 206,
                clientKey = "VISIONOS",
                alreadySwappedClients = emptySet(),
            ),
        )
    }

    @Test
    fun preloadTargetSelectorPicksSingleNextTrackWithUpNextOverAutomixAndRespectsRepeatOne() {
        fun online(vid: String) = Track(
            id = YouTubeMusicClient.stableOnlineTrackId(vid),
            uriString = "",
            title = vid,
            artist = "Artist",
            album = "",
            durationMs = 180_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = vid,
            isOnline = true,
        )
        val cur = online("cur")
        val up1 = online("up1")
        val up2 = online("up2")
        val auto1 = online("auto1")

        // Up Next[0] beats Automix[0].
        assertEquals(
            up1,
            PreloadTargetSelector.selectNextTarget(RepeatModeState.OFF, cur, listOf(cur, up1, up2), 0, true, listOf(auto1)),
        )
        // Repeat ONE returns null (never wastes bandwidth preloading n+1).
        assertNull(
            PreloadTargetSelector.selectNextTarget(RepeatModeState.ONE, cur, listOf(cur, up1), 0, true, listOf(auto1)),
        )
        // Empty Up Next + Automix enabled -> picks first Automix track different from current.
        assertEquals(
            auto1,
            PreloadTargetSelector.selectNextTarget(RepeatModeState.OFF, cur, listOf(cur), 0, true, listOf(cur, auto1)),
        )
        // Empty Up Next + Automix disabled -> null.
        assertNull(
            PreloadTargetSelector.selectNextTarget(RepeatModeState.OFF, cur, listOf(cur), 0, false, listOf(auto1)),
        )
        // Head slice length caps strictly at 512 KiB or clen when shorter.
        assertEquals(PreloadedHeadCache.MAX_HEAD_BYTES.toLong(), PreloadTargetSelector.computeHeadSliceLength(2_376_013L))
        assertEquals(123_456L, PreloadTargetSelector.computeHeadSliceLength(123_456L))
    }

    @Test
    fun headSliceCursorHandsOffToExactHttpOffsetWithZeroGapsOrDupes() {
        val total = ByteArray(1024) { (it * 31 + 7).toByte() }
        val head = total.copyOfRange(0, 300)
        val cursor = HeadSliceCursor(head, startPos = 0L)
        val out = ByteArray(1024)
        var written = 0
        val scratch = ByteArray(128)
        while (cursor.isActive) {
            val n = cursor.read(scratch, 0, scratch.size)
            assertTrue(n > 0)
            System.arraycopy(scratch, 0, out, written, n)
            written += n
        }
        // Cursor must stop at exact head.size (300) so HTTP Range resumes at bytes=300-...
        assertEquals(300, written)
        assertEquals(300L, cursor.position)
        assertEquals(0, cursor.read(scratch, 0, scratch.size))
        // Simulate HTTP Range tail starting at exact cursor.position (300).
        System.arraycopy(total, cursor.position.toInt(), out, written, total.size - cursor.position.toInt())
        assertTrue(total.contentEquals(out))
    }

    @Test
    fun recoveryRejectsBackupReturning403PastOneMibAndAllowsShortStreams() {
        // Backup > 1 MiB (e.g. unprobed itag=140 AAC clen=3,785,011) MUST explicitly return HTTP 206.
        assertFalse(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 3_785_011L, pastThresholdProbeCode = 403))
        assertFalse(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 3_785_011L, pastThresholdProbeCode = 404))
        assertFalse(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 3_785_011L, pastThresholdProbeCode = null))
        assertFalse(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 3_785_011L, pastThresholdProbeCode = 200))
        assertTrue(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 3_785_011L, pastThresholdProbeCode = 206))
        // Short streams <= 1 MiB skip the range probe and are allowed.
        assertTrue(StreamRecovery.isRecoveryCandidateVerified(contentLengthBytes = 900_000L, pastThresholdProbeCode = null))
    }

    @Test
    fun recoveryExcludesFailedUrlAndClientItagWithoutBlacklistingFreshVisionOsUrls() {
        val failedOpus = ResolvedStream(
            url = "https://rr1.googlevideo.com/bad-251",
            mimeType = "audio/webm",
            bitrateBps = 131_000,
            userAgent = "UA",
            itag = 251,
            client = "VISIONOS",
        )
        val failedAac = ResolvedStream(
            url = "https://rr1.googlevideo.com/bad-140",
            mimeType = "audio/mp4",
            bitrateBps = 129_000,
            userAgent = "UA",
            itag = 140,
            client = "VISIONOS",
        )
        val freshOpus = failedOpus.copy(url = "https://rr1.googlevideo.com/fresh-251")

        // Same recovery pass excludes failed URL and failed (VISIONOS, 140) pair from looping.
        val backups = StreamRecovery.filterNonFailedCandidates(
            candidates = listOf(failedOpus, failedAac),
            failedUrls = setOf(failedOpus.url),
            failedClientItags = setOf(StreamRecovery.clientItagKey("VISIONOS", 140)),
        )
        assertTrue(backups.isEmpty())

        // Fresh VISIONOS URL pass (new cpn) filters only by exact failedUrls so VISIONOS is never blacklisted.
        val fresh = StreamRecovery.filterNonFailedCandidates(
            candidates = listOf(failedOpus, freshOpus),
            failedUrls = setOf(failedOpus.url),
            failedClientItags = emptySet(),
        )
        assertEquals(listOf(freshOpus), fresh)
    }

    @Test
    fun visitorDataInvalidationAndAndroidVrNegativeCacheWorkAsExpected() {
        YouTubeMusicClient.updateCachedVisitorData("CgtVbnRlc3RlZFZpc2l0b3I%3D", nowMs = 1_000L)
        assertEquals("CgtVbnRlc3RlZFZpc2l0b3I%3D", YouTubeMusicClient.getCachedVisitorData(nowMs = 2_000L))
        YouTubeMusicClient.invalidateCachedVisitorData()
        assertEquals("", YouTubeMusicClient.getCachedVisitorData(nowMs = 2_000L))

        YouTubeMusicClient.clearClientNegativeCache()
        assertFalse(YouTubeMusicClient.isClientNegativeCached("ANDROID_VR", nowMs = 1_000L))
        YouTubeMusicClient.markClientLoginRequired("ANDROID_VR", nowMs = 1_000L)
        assertTrue(YouTubeMusicClient.isClientNegativeCached("ANDROID_VR", nowMs = 5_000L))
        assertFalse(YouTubeMusicClient.isClientNegativeCached("VISIONOS", nowMs = 5_000L))
        assertFalse(YouTubeMusicClient.isClientNegativeCached("ANDROID_VR", nowMs = 11L * 60L * 1000L))
        YouTubeMusicClient.clearClientNegativeCache()
    }

    @Test
    fun clientItagKeyNormalizesCaseAndWhitespace() {
        assertEquals("VISIONOS:140", StreamRecovery.clientItagKey(" visionos ", 140))
        assertEquals("VISIONOS:251", StreamRecovery.clientItagKey("VISIONOS", 251))
        assertTrue(StreamRecovery.isNegativeCacheActive(cachedUntilMs = 2_000L, nowMs = 1_999L))
        assertFalse(StreamRecovery.isNegativeCacheActive(cachedUntilMs = 2_000L, nowMs = 2_000L))
    }

    @Test
    fun recentUrlCacheHitsAndPreservesBitrateBps() {
        val cache = RecentResolvedUrlCache(maxEntries = 10, ttlMs = 7_200_000L)
        val stream = ResolvedStream(
            url = "https://rr1.googlevideo.com/videoplayback?itag=251&c=VISIONOS&clen=3835036",
            mimeType = "audio/webm",
            bitrateBps = 131_000,
            userAgent = "UA",
            durationMs = 234_000L,
            itag = 251,
            client = "VISIONOS",
        )
        cache.put("HZbsLxL7GeM", stream, nowMs = 1_000L)
        val hit = cache.get("HZbsLxL7GeM", nowMs = 15_000L)
        assertNotNull(hit)
        assertEquals(stream.url, hit!!.stream.url)
        assertEquals(131_000, hit.stream.bitrateBps)
        assertEquals(251, hit.stream.itag)
        assertEquals("VISIONOS", hit.stream.client)
        assertEquals(3_835_036L, hit.contentLength)
        assertEquals(1_000L, hit.cachedAtMs)
    }

    @Test
    fun recentUrlCacheEvictsOldestWhenOverMaxEntriesAndRetainsMru() {
        val cache = RecentResolvedUrlCache(maxEntries = 3, ttlMs = 7_200_000L)
        fun mk(id: String) = ResolvedStream(
            url = "https://rr1.googlevideo.com/$id?clen=2000000",
            mimeType = "audio/webm",
            bitrateBps = 130_000,
            userAgent = "UA",
            itag = 251,
            client = "VISIONOS",
        )
        cache.put("v1", mk("v1"), nowMs = 1L)
        cache.put("v2", mk("v2"), nowMs = 2L)
        cache.put("v3", mk("v3"), nowMs = 3L)
        // Touch v1 so v2 becomes the least-recently-used entry.
        assertNotNull(cache.get("v1", nowMs = 4L))
        cache.put("v4", mk("v4"), nowMs = 5L)
        assertEquals(3, cache.size())
        assertNull(cache.get("v2", nowMs = 6L))
        assertNotNull(cache.get("v1", nowMs = 6L))
        assertNotNull(cache.get("v3", nowMs = 6L))
        assertNotNull(cache.get("v4", nowMs = 6L))
    }

    @Test
    fun recentUrlCacheReturnsNullOnTtlExpiration() {
        val cache = RecentResolvedUrlCache(maxEntries = 10, ttlMs = 60_000L)
        val s = ResolvedStream(
            url = "https://rr1.googlevideo.com/ttl?clen=2000000",
            mimeType = "audio/webm",
            bitrateBps = 128_000,
            userAgent = "UA",
            itag = 251,
            client = "VISIONOS",
        )
        cache.put("ttl1", s, nowMs = 10_000L)
        assertNotNull(cache.get("ttl1", nowMs = 69_999L))
        assertNull(cache.get("ttl1", nowMs = 70_000L))
        assertEquals(0, cache.size())
    }

    @Test
    fun recentUrlCacheEvictOn403RemovesEntryCleanly() {
        val cache = RecentResolvedUrlCache(maxEntries = 10, ttlMs = 7_200_000L)
        val badUrl = "https://rr1.googlevideo.com/bad403?itag=251&c=VISIONOS&clen=3835036"
        val s = ResolvedStream(
            url = badUrl,
            mimeType = "audio/webm",
            bitrateBps = 131_000,
            userAgent = "UA",
            itag = 251,
            client = "VISIONOS",
        )
        cache.put("HZbsLxL7GeM", s, nowMs = 1_000L)
        assertNotNull(cache.get("HZbsLxL7GeM", nowMs = 2_000L))
        cache.evictUrl(badUrl)
        assertNull(cache.get("HZbsLxL7GeM", nowMs = 3_000L))
        assertEquals(0, cache.size())
    }

    @Test
    fun shouldUseHttpEngineGatesOnApi34OrSExtension7() {
        assertTrue(shouldUseHttpEngine(sdkInt = 36, sExtensionVersion = 24))
        assertTrue(shouldUseHttpEngine(sdkInt = 34, sExtensionVersion = 0))
        assertTrue(shouldUseHttpEngine(sdkInt = 33, sExtensionVersion = 7))
        assertFalse(shouldUseHttpEngine(sdkInt = 33, sExtensionVersion = 6))
        assertFalse(shouldUseHttpEngine(sdkInt = 31, sExtensionVersion = 6))
        assertFalse(shouldUseHttpEngine(sdkInt = 26, sExtensionVersion = 0))
    }

    @Test
    fun lyricsEarlyExitNeverShortcutsWhileTtmlProvidersRemainOrScoreIsBeatable() {
        val plain = ParsedLyrics(
            lines = listOf(LyricLine(0L, 2_000L, "Hello")),
            isSynced = false,
            isWordSynced = false,
            formatTag = "Text",
            source = "LRCLIB",
        )
        val ttmlBg = ParsedLyrics(
            lines = listOf(LyricLine(0L, 2_000L, "Hello", backgroundText = "yeah")),
            isSynced = true,
            isWordSynced = true,
            isOfficialTtml = true,
            formatTag = "TTML",
            source = "Unison",
        )
        // Faster plain/low-rank response never short-circuits.
        assertFalse(LyricsRepository.canShortCircuitWithWinner(LyricsRepository.rankScore(plain), ttmlProvidersRemaining = 0))
        // Even an authoritative TTML+bg winner waits until ALL sibling TTML providers finish.
        assertFalse(LyricsRepository.canShortCircuitWithWinner(LyricsRepository.rankScore(ttmlBg), ttmlProvidersRemaining = 1))
        // Only once all TTML providers returned and rank >= UNBEATABLE_TTML_SCORE (4500) may we cancel lower tiers.
        assertTrue(LyricsRepository.canShortCircuitWithWinner(LyricsRepository.rankScore(ttmlBg), ttmlProvidersRemaining = 0))
        assertTrue(LyricsRepository.rankScore(ttmlBg) > LyricsRepository.rankScore(plain))
    }

    @Test
    fun lyricsPreloadSkipReasonEnforcesDurationMetadataAndCacheHit() {
        val valid = Track(
            id = 1L,
            uriString = "",
            title = "Starboy",
            artist = "The Weeknd",
            album = "Starboy",
            durationMs = 230_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "34Na4j8AVgA",
            isOnline = true,
        )
        assertNull(LyricsRepository.lyricsPreloadSkipReason(valid, allowOnline = true, hasCachedEntry = false))
        assertEquals("sqlite-hit", LyricsRepository.lyricsPreloadSkipReason(valid, allowOnline = true, hasCachedEntry = true))
        assertEquals("missing-duration", LyricsRepository.lyricsPreloadSkipReason(valid.copy(durationMs = 0L), allowOnline = true))
        assertEquals("missing-artist", LyricsRepository.lyricsPreloadSkipReason(valid.copy(artist = "Unknown Artist"), allowOnline = true))
        assertEquals("missing-title", LyricsRepository.lyricsPreloadSkipReason(valid.copy(title = "(Official Video)"), allowOnline = true))
        assertEquals("not-online", LyricsRepository.lyricsPreloadSkipReason(valid.copy(isOnline = false), allowOnline = true))
        assertEquals("offline-setting", LyricsRepository.lyricsPreloadSkipReason(valid, allowOnline = false))
    }

    @Test
    fun lyricsSanitizerAndFormatLabelRejectNullAndBlankPayloads() {
        val nullOnly = ParsedLyrics(
            lines = listOf(LyricLine(0L, 1_000L, "null")),
            isSynced = false,
            isWordSynced = false,
            formatTag = "Text",
            source = "Bad",
        )
        assertFalse(hasUsableLyrics(nullOnly))
        assertEquals("none", LyricsRepository.formatLabel(nullOnly))
        assertEquals("none", LyricsRepository.formatLabel(null))

        val ttml = ParsedLyrics(
            lines = listOf(LyricLine(0L, 1_000L, "Real lyric")),
            isSynced = true,
            isWordSynced = true,
            formatTag = "TTML",
            source = "Unison",
        )
        assertEquals("ttml", LyricsRepository.formatLabel(ttml))
        assertEquals("lrc", LyricsRepository.formatLabel(ttml.copy(isWordSynced = false, formatTag = "LRC")))
        assertEquals("plain", LyricsRepository.formatLabel(ttml.copy(isSynced = false, isWordSynced = false, formatTag = "Text")))
    }

    @Test
    fun lyricsPublishStalenessGuardDropsLateResponsesAcrossTrackSwitchesAndBounces() {
        assertTrue(LyricsRepository.shouldPublishLyricsResult("yt:a", "yt:a", expectedGeneration = 4L, activeGeneration = 4L))
        // Different track -> dropped.
        assertFalse(LyricsRepository.shouldPublishLyricsResult("yt:a", "yt:b", expectedGeneration = 4L, activeGeneration = 4L))
        // Same track bounced rapidly (stale generation) -> dropped.
        assertFalse(LyricsRepository.shouldPublishLyricsResult("yt:a", "yt:a", expectedGeneration = 3L, activeGeneration = 4L))
        assertFalse(LyricsRepository.shouldPublishLyricsResult("", "", expectedGeneration = 4L, activeGeneration = 4L))
    }

    @Test
    fun pastThresholdProbeUsesRealSliceRangeCappedToContentLength() {
        // Short and exact-1-MiB streams skip probing cleanly (no 416).
        assertNull(StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 1_048_576L))
        // 1 byte over 1 MiB clamps cleanly to the last byte.
        assertEquals(
            "bytes=1048576-1048576",
            StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 1_048_577L),
        )
        // Normal progressive stream (e.g. Starboy clen=4218105) probes exact 1 MiB slice past 1 MiB.
        assertEquals(
            "bytes=1048576-2097151",
            StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 4_218_105L),
        )
        // Mid-sized stream (> 1 MiB, < 2 MiB) caps endByte to clen - 1.
        assertEquals(
            "bytes=1048576-1499999",
            StreamRecovery.buildPastThresholdProbeRange(contentLengthBytes = 1_500_000L),
        )
        // Mobile slice client uses 512 KiB slice past 1 MiB.
        assertEquals(
            "bytes=1048576-1572863",
            StreamRecovery.buildPastThresholdProbeRange(
                contentLengthBytes = 4_218_105L,
                maxProbeSliceBytes = StreamRecovery.MOBILE_PROBE_SLICE_BYTES,
            ),
        )
    }

    @Test
    fun extractItagAndContentLengthHandleMissingZeroAndQueryDelimiters() {
        // itag extraction works for both `?` and `&` delimiters and ignores non-numeric / missing values.
        assertEquals("251", StreamRecovery.extractItagFromUrl("https://rr1.googlevideo.com/videoplayback?itag=251&clen=4218105"))
        assertEquals("140", StreamRecovery.extractItagFromUrl("https://rr1.googlevideo.com/videoplayback?expire=1&itag=140&c=VISIONOS"))
        assertEquals("", StreamRecovery.extractItagFromUrl("https://rr1.googlevideo.com/videoplayback?myitag=251"))
        assertEquals("", StreamRecovery.extractItagFromUrl("https://rr1.googlevideo.com/videoplayback?itag=abc"))
        assertEquals("", StreamRecovery.extractItagFromUrl("https://rr1.googlevideo.com/videoplayback"))

        // clen extraction returns -1L for missing, zero, or non-numeric values.
        assertEquals(4_218_105L, StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?clen=4218105&itag=251"))
        assertEquals(-1L, StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?clen=0"))
        assertEquals(-1L, StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?clen=xyz"))
        assertEquals(-1L, StreamRecovery.extractContentLengthFromUrl("https://rr1.googlevideo.com/videoplayback?myclen=9999"))
    }

    @Test
    fun playNextInsertsAtFrontOfUpcomingWhileAddToQueueAppendsFifo() {
        val cur = testTrack(1, online = true)
        val a = testTrack(2, online = true)
        val b = testTrack(3, online = true)
        val c = testTrack(4, online = true)

        // Add Queue appends FIFO: [a] -> [a, b].
        val fifo = QueueLogic.enqueueUpNextFifo(cur, QueueLogic.enqueueUpNextFifo(cur, emptyList(), a), b)
        assertEquals(listOf(a.ytVideoId, b.ytVideoId), fifo.map { it.ytVideoId })

        // Play Next inserts at index 0 ahead of [a, b]: [c, a, b].
        val withPlayNext = QueueLogic.enqueuePlayNext(cur, fifo, c)
        assertEquals(listOf(c.ytVideoId, a.ytVideoId, b.ytVideoId), withPlayNext.map { it.ytVideoId })

        // Play Next on a track already later in upcoming moves it to front without duplicating.
        val moved = QueueLogic.enqueuePlayNext(cur, withPlayNext, b)
        assertEquals(listOf(b.ytVideoId, c.ytVideoId, a.ytVideoId), moved.map { it.ytVideoId })

        // Guards current track and already-first item as no-ops.
        assertEquals(moved, QueueLogic.enqueuePlayNext(cur, moved, cur))
        assertEquals(moved, QueueLogic.enqueuePlayNext(cur, moved, b))
    }

    @Test
    fun preloadedStreamEvictionClearsSlotOnRejectedUrl() {
        val badUrl = "https://rr1.googlevideo.com/videoplayback?itag=251&clen=4218105&id=bad"
        val otherUrl = "https://rr1.googlevideo.com/videoplayback?itag=251&clen=4218105&id=other"
        PreloadedHeadCache.put(badUrl, byteArrayOf(1, 2, 3), 4_218_105L)
        val controller = PlaybackRecoveryController(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            trackKeyOf = { it?.ytVideoId.orEmpty() },
            currentTrackKey = { "" },
            allowLowBandwidthFallback = { false },
            onResolvingChanged = {},
            onStartResolvedStream = { _, _, _ -> },
            onError = {},
        )
        // Evicting an unrelated URL keeps the slotted entry intact.
        controller.evictRejectedStreamUrl(otherUrl)
        assertNotNull(PreloadedHeadCache.get(badUrl))
        // Evicting the rejected URL clears PreloadedHeadCache cleanly (matching onPlayerError).
        controller.evictRejectedStreamUrl(badUrl)
        assertNull(PreloadedHeadCache.get(badUrl))
    }

    @Test
    fun shouldBlockFadedControlsInputBlocksHiddenAndMidFadeAllowsVisible() {
        assertTrue(shouldBlockFadedControlsInput(controlsVisible = false, controlsAlpha = 0f))
        assertTrue(shouldBlockFadedControlsInput(controlsVisible = false, controlsAlpha = 0.85f))
        assertTrue(shouldBlockFadedControlsInput(controlsVisible = false, controlsAlpha = 1f))
        assertTrue(shouldBlockFadedControlsInput(controlsVisible = true, controlsAlpha = 0f))
        assertTrue(shouldBlockFadedControlsInput(controlsVisible = true, controlsAlpha = 0.49f))
        assertFalse(shouldBlockFadedControlsInput(controlsVisible = true, controlsAlpha = 0.5f))
        assertFalse(shouldBlockFadedControlsInput(controlsVisible = true, controlsAlpha = 1f))
    }

    @Test
    fun fadedControlsGestureLatchStaysBlockedUntilRelease() {
        // DOWN arrives while faded -> latch blocked = true.
        var blockedGesture = shouldBlockFadedControlsInput(controlsVisible = false, controlsAlpha = 0f)
        assertTrue(blockedGesture)
        // Even if controls become visible and opaque before MOVE/UP, the latched gesture stays blocked.
        val controlsFadeInMidGesture = shouldBlockFadedControlsInput(controlsVisible = true, controlsAlpha = 1f)
        assertFalse(controlsFadeInMidGesture)
        assertTrue(blockedGesture)
        // Next gesture starting after release evaluates fresh visibility state and is allowed.
        blockedGesture = controlsFadeInMidGesture
        assertFalse(blockedGesture)
    }

    @Test
    fun parseArtistPageHandlesFullOacAndMinimalTopicChannel() {
        val oacJson = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "The Weeknd" } ] },
                  "description": { "runs": [ { "text": "Canadian singer and songwriter." } ] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscriberCountText": { "simpleText": "37.2M subscribers" }
                    }
                  },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [ { "url": "https://lh3.googleusercontent.com/abc=w120-h120", "width": 120 } ] }
                    }
                  },
                  "playButton": {
                    "buttonRenderer": {
                      "navigationEndpoint": { "watchEndpoint": { "videoId": "3_g2un5M350", "playlistId": "OLAK5uy_shuffle" } }
                    }
                  },
                  "startRadioButton": {
                    "buttonRenderer": {
                      "navigationEndpoint": { "watchEndpoint": { "playlistId": "RDEMweeknd" } }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "bottomEndpoint": { "browseEndpoint": { "browseId": "VLPLtopsongs" } },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "3_g2un5M350" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Starboy" } ] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                                          { "text": "The Weeknd", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC0WP5P-ufpRfjbNrmOWwLBQ" } } },
                                          { "text": " • " },
                                          { "text": "Starboy", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_starboy" } } },
                                          { "text": " • 3:50" }
                                        ] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Albums" } ] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [ { "text": "After Hours" } ] },
                                    "subtitle": { "runs": [ { "text": "Album • 2020" } ] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_afterhours" } }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Singles & EPs" } ] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [ { "text": "Timeless" } ] },
                                    "subtitle": { "runs": [ { "text": "Single • 2024" } ] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_timeless" } }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Fans might also like" } ] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [ { "text": "Hans Zimmer" } ] },
                                    "subtitle": { "runs": [ { "text": "2M subscribers" } ] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "UCzimmer123" } }
                                  }
                                }]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val oac = YouTubeMusicClient.parseArtistPage("UC0WP5P-ufpRfjbNrmOWwLBQ", oacJson)
        assertNotNull(oac)
        assertEquals("The Weeknd", oac!!.name)
        assertEquals("37.2M subscribers", oac.subscribers)
        assertEquals("Canadian singer and songwriter.", oac.description)
        assertTrue(oac.thumbnailUrl.contains("=w1080-h1080"))
        assertEquals("OLAK5uy_shuffle", oac.shufflePlaylistId)
        assertEquals("RDEMweeknd", oac.radioPlaylistId)
        assertEquals("VLPLtopsongs", oac.topSongsPlaylistId)
        assertEquals(1, oac.topSongs.size)
        assertEquals("MPREb_starboy", oac.topSongs.first().albumBrowseId)
        assertEquals(1, oac.albums.size)
        assertEquals("2020", oac.albums.first().year)
        assertEquals(1, oac.singles.size)
        assertTrue(oac.singles.first().isSingle)
        assertEquals(1, oac.relatedArtists.size)
        assertEquals("UCzimmer123", oac.relatedArtists.first().browseId)

        // Minimal Topic channel: missing bio, subscribers, singles, radio, and shuffle playlists.
        val topicJson = """
            {
              "header": {
                "musicVisualHeaderRenderer": {
                  "title": { "runs": [ { "text": "Satinder Sartaaj" } ] }
                }
              },
              "contents": {
                "musicShelfRenderer": {
                  "contents": [{
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": { "videoId": "WqHzTIjoooQ" },
                      "flexColumns": [
                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Udaarian" } ] } } },
                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Satinder Sartaaj • 4:28" } ] } } }
                      ]
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val topic = YouTubeMusicClient.parseArtistPage("UCsartaajTopic", topicJson)
        assertNotNull(topic)
        assertEquals("Satinder Sartaaj", topic!!.name)
        assertEquals("", topic.description)
        assertEquals("", topic.subscribers)
        assertEquals("", topic.radioPlaylistId)
        assertTrue(topic.albums.isEmpty())
        assertTrue(topic.singles.isEmpty())
        assertTrue(topic.relatedArtists.isEmpty())
        assertEquals(1, topic.topSongs.size)
        assertEquals("UCsartaajTopic", topic.topSongs.first().artistBrowseId)
    }

    @Test
    fun artistNavStackSupportsRelatedArtistBackNavigationAndDedup() {
        var stack = ArtistNavStack()
        val weeknd = ArtistNavEntry("UCweeknd", "The Weeknd")
        val zimmer = ArtistNavEntry("UCzimmer", "Hans Zimmer")
        stack = stack.push(weeknd).push(weeknd) // consecutive duplicate ignored
        assertEquals(1, stack.entries.size)
        stack = stack.push(zimmer)
        assertEquals("UCzimmer", stack.current?.browseId)
        stack = stack.pop()
        assertEquals("UCweeknd", stack.current?.browseId)
        stack = stack.pop()
        assertFalse(stack.isNotEmpty)
    }

    @Test
    fun artistRequestGuardDiscardsStaleFetchAndCacheRetainsRecentPage() {
        val guard = ArtistRequestGuard()
        val t1 = guard.next()
        val t2 = guard.next()
        assertFalse(guard.isCurrent(t1))
        assertTrue(guard.isCurrent(t2))
        guard.invalidate()
        assertFalse(guard.isCurrent(t2))

        val cache = ArtistPageCache(maxEntries = 2)
        val p1 = com.mochy.android.online.OnlineArtistPage("UC1", "The Weeknd")
        val p2 = com.mochy.android.online.OnlineArtistPage("UC2", "Satinder Sartaaj")
        val p3 = com.mochy.android.online.OnlineArtistPage("UC3", "Hans Zimmer")
        cache.put("UC1", p1)
        cache.put("UC2", p2)
        assertNotNull(cache.get("UC1")) // touch UC1 so UC2 becomes oldest
        cache.put("UC3", p3)
        assertNotNull(cache.get("UC1"))
        assertNull(cache.get("UC2"))
        assertNotNull(cache.get("UC3"))
    }

    @Test
    fun backActionPopsOnlineAlbumBeforeArtistPage() {
        val albumOverArtist = BackNavSnapshot(
            hasOpenOnlinePlaylist = true,
            hasOpenArtistPage = true,
            activeTab = 1,
        )
        assertEquals(BackAction.CLOSE_ONLINE_PLAYLIST, resolveBackAction(albumOverArtist))

        val artistOnly = BackNavSnapshot(
            hasOpenOnlinePlaylist = false,
            hasOpenArtistPage = true,
            activeTab = 1,
            searchQuery = "the weeknd",
        )
        assertEquals(BackAction.CLOSE_ARTIST_PAGE, resolveBackAction(artistOnly))
    }

    @Test
    fun formatTrackSubtitleStripsYtMusicLabelsWithoutDanglingSeparators() {
        assertEquals("", FormatBadge.cleanDisplayAlbum("YT Music"))
        assertEquals("", FormatBadge.cleanDisplayAlbum("youtube music"))
        assertEquals("After Hours", FormatBadge.cleanDisplayAlbum("After Hours • YT Music"))
        assertEquals("The Weeknd", FormatBadge.formatTrackSubtitle("The Weeknd", "YT Music"))
        assertEquals("The Weeknd • Starboy", FormatBadge.formatTrackSubtitle("The Weeknd", "Starboy"))
        assertEquals("The Weeknd • After Hours", FormatBadge.formatTrackSubtitle("The Weeknd", "After Hours • YT Music"))
        assertEquals("Satinder Sartaaj", FormatBadge.formatTrackSubtitle("Satinder Sartaaj", "Unknown Album", "YT Music"))
    }

    @Test
    fun parseAlbumPagePropagatesHeaderArtworkAndMetadataWithoutYtMusicLabel() {
        val albumJson = """
            {
              "header": {
                "musicResponsiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "Starboy" } ] },
                  "subtitle": { "runs": [ { "text": "Album • 2016" } ] },
                  "straplineTextOne": {
                    "runs": [
                      { "text": "The Weeknd", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC0WP5P-ufpRfjbNrmOWwLBQ" } } }
                    ]
                  },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [ { "url": "https://lh3.googleusercontent.com/starboy=w120-h120", "width": 120 } ] }
                    }
                  }
                }
              },
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "playlistItemData": { "videoId": "3_g2un5M350" },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Starboy" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "3:50" } ] } } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val page = YouTubeMusicClient.parseAlbumPage("MPREb_starboy", albumJson)
        assertTrue(page.isAlbum)
        assertEquals("Starboy", page.title)
        assertEquals("The Weeknd", page.artistName)
        assertEquals("UC0WP5P-ufpRfjbNrmOWwLBQ", page.artistBrowseId)
        assertEquals("2016", page.year)
        assertTrue(page.artworkUrl.contains("=w544-h544"))
        assertEquals(1, page.tracks.size)
        val t = page.tracks.first()
        assertEquals(page.artworkUrl, t.artUrl)
        assertEquals("The Weeknd", t.artist)
        assertEquals("Starboy", t.album)
        assertEquals("MPREb_starboy", t.albumBrowseId)
        assertEquals(2016, t.year)
        assertFalse(t.artist.contains("YouTube Music", ignoreCase = true))

        // Fallback card artwork is used when header omits thumbnail entirely.
        val noHeaderArt = YouTubeMusicClient.parseAlbumPage(
            browseId = "MPREb_fallback",
            json = """{"header":{"musicDetailHeaderRenderer":{"title":{"runs":[{"text":"After Hours"}]}}},"contents":{}}""",
            fallbackArtworkUrl = "https://example.com/fallback.jpg",
            fallbackArtistName = "The Weeknd",
        )
        assertEquals("https://example.com/fallback.jpg", noHeaderArt.artworkUrl)
        assertEquals("The Weeknd", noHeaderArt.artistName)
    }

    @Test
    fun parseArtistPageOptionalShelvesDefaultEmptyOnMinimalTopicChannel() {
        val minimal = YouTubeMusicClient.parseArtistPage(
            "UCsartaajTopic",
            """{"header":{"musicVisualHeaderRenderer":{"title":{"runs":[{"text":"Satinder Sartaaj"}]}}},"contents":{}}""",
        )
        assertNotNull(minimal)
        assertNull(minimal!!.latestRelease)
        assertTrue(minimal.musicVideos.isEmpty())
        assertTrue(minimal.liveAlbums.isEmpty())
        assertTrue(minimal.compilations.isEmpty())
        assertTrue(minimal.appearsOn.isEmpty())
        assertTrue(minimal.playlists.isEmpty())
    }

    @Test
    fun officialAudioSwapPrefersAtvOverOmvAndUgcAndPreservesAlbumMetadata() {
        val albumJson = """
            {
              "header": {
                "musicResponsiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "The Highlights (Deluxe)" } ] },
                  "subtitle": { "runs": [ { "text": "Album • 2024" } ] },
                  "straplineTextOne": {
                    "runs": [
                      {
                        "text": "The Weeknd",
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "UC0WP5P-ufpRfjbNrmOWwLBQ" } }
                      }
                    ]
                  },
                  "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [ { "url": "https://lh3.googleusercontent.com/highlights=w226-h226" } ] } } }
                }
              },
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "playlistItemData": { "videoId": "uPD0QOGTmMI" },
                        "overlay": {
                          "musicItemThumbnailOverlayRenderer": {
                            "content": {
                              "musicPlayButtonRenderer": {
                                "playNavigationEndpoint": {
                                  "watchEndpoint": {
                                    "videoId": "uPD0QOGTmMI",
                                    "watchEndpointMusicSupportedConfigs": {
                                      "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" }
                                    }
                                  }
                                }
                              }
                            }
                          }
                        },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Die For You" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "4:40" } ] } } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val albumTrack = YouTubeMusicClient.parseAlbumPage("MPREb_Ulsj5v7BPir", albumJson).tracks.single()
        assertEquals("MUSIC_VIDEO_TYPE_OMV", albumTrack.musicVideoType)
        assertTrue(YouTubeMusicClient.isNonOfficialVideoType(albumTrack.musicVideoType))

        val candidates = listOf(
            albumTrack.copy(ytVideoId = "omv1", musicVideoType = "MUSIC_VIDEO_TYPE_OMV"),
            albumTrack.copy(ytVideoId = "ugc1", musicVideoType = "MUSIC_VIDEO_TYPE_UGC"),
            Track(
                id = 999L,
                uriString = "",
                title = "Die For You",
                artist = "The Weeknd",
                album = "Starboy",
                durationMs = 260_000L,
                mimeType = "audio/webm",
                sizeBytes = 0L,
                ytVideoId = "QLCpqdqeoII",
                artUrl = "https://example.com/starboy.jpg",
                isOnline = true,
                musicVideoType = YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV,
            ),
        )
        val picked = YouTubeMusicClient.selectOfficialAudioCandidate(albumTrack, candidates)
        assertNotNull(picked)
        val swapped = YouTubeMusicClient.applyOfficialAudioSwap(albumTrack, picked!!)
        assertEquals(albumTrack.id, swapped.id)
        assertEquals("QLCpqdqeoII", swapped.ytVideoId)
        assertEquals(260_000L, swapped.durationMs)
        assertEquals(YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV, swapped.musicVideoType)
        assertEquals("The Highlights (Deluxe)", swapped.album)
        assertEquals("MPREb_Ulsj5v7BPir", swapped.albumBrowseId)
        assertEquals(albumTrack.artUrl, swapped.artUrl)
        assertEquals("The Weeknd", swapped.artist)
        assertEquals("UC0WP5P-ufpRfjbNrmOWwLBQ", swapped.artistBrowseId)
        assertEquals(2024, swapped.year)
    }

    @Test
    fun officialAudioMatchRejectsCoversRemixesLiveAndExtendedVariants() {
        val target = Track(
            id = 1L,
            uriString = "",
            title = "Die For You",
            artist = "The Weeknd",
            album = "The Highlights (Deluxe)",
            durationMs = 280_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "uPD0QOGTmMI",
            isOnline = true,
            musicVideoType = "MUSIC_VIDEO_TYPE_OMV",
        )
        val baseAtv = target.copy(ytVideoId = "QLCpqdqeoII", durationMs = 260_000L, musicVideoType = YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV)

        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(artist = "Cover Band")))
        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(title = "Die For You (Remix)")))
        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(title = "Die For You (Live)")))
        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(title = "Die For You (Slowed + Reverb)")))
        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(title = "Die For You (Extended)")))
        assertFalse(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv.copy(title = "Die For You (5th Year Anniversary Music Video)")))
        assertTrue(YouTubeMusicClient.isStrictOfficialAudioMatch(target, baseAtv))

        // Word-boundary check: "Deliver" must not be rejected for containing "live".
        val deliverTarget = target.copy(title = "Deliver", artist = "The Weeknd")
        assertTrue(
            YouTubeMusicClient.isStrictOfficialAudioMatch(
                deliverTarget,
                deliverTarget.copy(ytVideoId = "atvDeliver", musicVideoType = YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV),
            ),
        )
        // Featured artist syntax in title matches cleanly.
        val starboyTarget = target.copy(title = "Starboy (feat. Daft Punk)", ytVideoId = "34Na4j8AVgA")
        assertTrue(
            YouTubeMusicClient.isStrictOfficialAudioMatch(
                starboyTarget,
                starboyTarget.copy(title = "Starboy", artist = "The Weeknd & Daft Punk", ytVideoId = "3_g2un5M350", musicVideoType = YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV),
            ),
        )
    }

    @Test
    fun officialAudioMatchPreservesOriginalWhenNoAtvExists() {
        val target = Track(
            id = 2L,
            uriString = "",
            title = "São Paulo",
            artist = "The Weeknd",
            album = "Hurry Up Tomorrow",
            durationMs = 209_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "2kjolTLZ_Mg",
            isOnline = true,
            musicVideoType = "MUSIC_VIDEO_TYPE_OMV",
        )
        val nonAtvOnly = listOf(
            target.copy(ytVideoId = "otherOmv", musicVideoType = "MUSIC_VIDEO_TYPE_OMV"),
            target.copy(ytVideoId = "otherUgc", musicVideoType = "MUSIC_VIDEO_TYPE_UGC"),
            target.copy(ytVideoId = "wrongSong", title = "São Paulo (Remix)", musicVideoType = YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV),
        )
        assertNull(YouTubeMusicClient.selectOfficialAudioCandidate(target, nonAtvOnly))
        assertFalse(YouTubeMusicClient.isNonOfficialVideoType(YouTubeMusicClient.MUSIC_VIDEO_TYPE_ATV))
        assertFalse(YouTubeMusicClient.isNonOfficialVideoType(""))
    }

    @Test
    fun httpEngineDisabledOnAndroid11RegardlessOfExtensionVersion() {
        // Exact failing device profile: samsung SM-A307FN (Android 11 / SDK 30).
        assertFalse(shouldUseHttpEngine(sdkInt = 30, sExtensionVersion = 0))
        assertFalse(shouldUseHttpEngine(sdkInt = 30, sExtensionVersion = 7))
        assertFalse(shouldUseHttpEngine(sdkInt = 30, sExtensionVersion = 99))
        assertEquals(
            "DefaultHttpDataSource",
            selectHttpTransportLabel(sdkInt = 30, sExtensionVersion = 0, classAvailable = false),
        )
        assertEquals(
            "DefaultHttpDataSource",
            selectHttpTransportLabel(sdkInt = 30, sExtensionVersion = 12, classAvailable = true),
        )
    }

    @Test
    fun httpEngineRequiresBothApiGateAndClassAvailability() {
        assertFalse(shouldActivateHttpEngine(sdkInt = 34, sExtensionVersion = 0, classAvailable = false))
        assertFalse(shouldActivateHttpEngine(sdkInt = 36, sExtensionVersion = 24, classAvailable = false))
        assertEquals(
            "DefaultHttpDataSource",
            selectHttpTransportLabel(sdkInt = 34, sExtensionVersion = 0, classAvailable = false),
        )
        assertTrue(shouldActivateHttpEngine(sdkInt = 34, sExtensionVersion = 0, classAvailable = true))
        assertTrue(shouldActivateHttpEngine(sdkInt = 31, sExtensionVersion = 7, classAvailable = true))
        assertEquals(
            "HttpEngine(h2,quic)",
            selectHttpTransportLabel(sdkInt = 36, sExtensionVersion = 24, classAvailable = true),
        )
    }

    @Test
    fun artistHeroBannerPreservesNaturalAspectRatioOverSquareCrop() {
        val wideUrl = "https://lh3.googleusercontent.com/banner=w2880-h1200-p-l90-rj"
        val scaled = YouTubeMusicClient.upscaleArtistBannerUrl(wideUrl, naturalWidth = 2880, naturalHeight = 1200, maxWidth = 1600)
        assertEquals("https://lh3.googleusercontent.com/banner=w1600-h666-p-l90-rj", scaled)

        val midRes = "https://lh3.googleusercontent.com/weeknd=w1500-h625-p-l90-rj"
        assertEquals(midRes, YouTubeMusicClient.upscaleArtistBannerUrl(midRes, naturalWidth = 1500, naturalHeight = 625, maxWidth = 1600))

        // parseArtistPage must prefer header banner aspect ratio instead of forcing 1080x1080.
        val json = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "Sabrina Carpenter" } ] },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": {
                        "thumbnails": [
                          { "url": "https://lh3.googleusercontent.com/sc=w540-h225-p-l90-rj", "width": 540, "height": 225 },
                          { "url": "https://lh3.googleusercontent.com/sc=w2880-h1200-p-l90-rj", "width": 2880, "height": 1200 }
                        ]
                      }
                    }
                  }
                }
              },
              "contents": {}
            }
        """.trimIndent()
        val page = YouTubeMusicClient.parseArtistPage("UCz51ZodJbYUNfkdPHOjJKKw", json)
        assertNotNull(page)
        assertEquals("https://lh3.googleusercontent.com/sc=w1600-h666-p-l90-rj", page!!.thumbnailUrl)
        assertFalse(page.thumbnailUrl.contains("w1080-h1080"))
    }

    @Test
    fun heroRubberBandAndCollapseMathAreMonotonicAndBounded() {
        assertEquals(0f, computeHeroRubberBandPx(-40f, 220f), 0.0001f)
        assertEquals(0f, computeHeroRubberBandPx(0f, 220f), 0.0001f)
        val p1 = computeHeroRubberBandPx(60f, 220f)
        val p2 = computeHeroRubberBandPx(220f, 220f)
        val p3 = computeHeroRubberBandPx(2000f, 220f)
        assertTrue(p1 > 0f && p2 > p1 && p3 > p2)
        assertTrue(p3 < 220f)

        assertEquals(0f, computeHeroCollapseProgress(0, -10, 290f), 0.0001f)
        assertEquals(0f, computeHeroCollapseProgress(0, 0, 290f), 0.0001f)
        assertEquals(0.5f, computeHeroCollapseProgress(0, 145, 290f), 0.001f)
        assertEquals(1f, computeHeroCollapseProgress(0, 900, 290f), 0.0001f)
        assertEquals(1f, computeHeroCollapseProgress(1, 0, 290f), 0.0001f)

        assertEquals(48f, computeHeroParallaxTranslationPx(0, 100, 0.48f), 0.001f)
        assertEquals(0f, computeHeroParallaxTranslationPx(1, 100, 0.48f), 0.001f)
    }

    @Test
    fun searchParsersHandleAlbumsPlaylistsAnd16x9VideosWithoutSourceLabels() {
        val albumsJson = """
            {
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_ZtL0VBWjW1F" } },
                        "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [ { "url": "https://lh3.googleusercontent.com/thu=w544-h544-l90-rj", "width": 544 } ] } } },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Thursday" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Album • The Weeknd • 2011" } ] } } }
                        ]
                      }
                    },
                    {
                      "musicResponsiveListItemRenderer": {
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_single1" } },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Hong Kong" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Single • The Weeknd • 2026" } ] } } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val albums = YouTubeMusicClient.parseSearchAlbums(albumsJson)
        assertEquals(2, albums.size)
        assertEquals("MPREb_ZtL0VBWjW1F", albums[0].browseId)
        assertEquals("2011", albums[0].year)
        assertFalse(albums[0].isSingle)
        assertTrue(albums[1].isSingle)

        val playlistsJson = """
            {
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "VLRDCLAK5uy_abc" } },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Presenting The Weeknd" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "YouTube Music • 54 songs" } ] } } }
                        ]
                      }
                    },
                    {
                      "musicResponsiveListItemRenderer": {
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "PLxyz123" } },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Late Night Mix" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Fan Curator • 2.5K views" } ] } } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val playlists = YouTubeMusicClient.parseSearchPlaylists(playlistsJson)
        assertEquals(2, playlists.size)
        assertEquals("VLRDCLAK5uy_abc", playlists[0].playlistId)
        assertEquals("54 songs", playlists[0].subtitle)
        assertFalse(playlists[0].subtitle.contains("YouTube Music", ignoreCase = true))
        assertEquals("PLxyz123", playlists[1].playlistId)

        val videoThumbUrl = "https://i.ytimg.com/vi/ZGDGdRIxvd0/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=abc"
        val videosJson = """
            {
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {
                      "musicResponsiveListItemRenderer": {
                        "playlistItemData": { "videoId": "ZGDGdRIxvd0" },
                        "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [ { "url": "$videoThumbUrl", "width": 400, "height": 225 } ] } } },
                        "overlay": {
                          "musicItemThumbnailOverlayRenderer": {
                            "content": {
                              "musicPlayButtonRenderer": {
                                "playNavigationEndpoint": {
                                  "watchEndpoint": {
                                    "videoId": "ZGDGdRIxvd0",
                                    "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" } }
                                  }
                                }
                              }
                            }
                          }
                        },
                        "flexColumns": [
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Lost in the Fire (Official Video)" } ] } } },
                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Gesaffelstein & The Weeknd • YouTube Music • 273M views • 3:20" } ] } } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val videos = YouTubeMusicClient.parseSearchVideos(videosJson)
        assertEquals(1, videos.size)
        assertTrue(videos[0].preferVideo)
        assertEquals("MUSIC_VIDEO_TYPE_OMV", videos[0].musicVideoType)
        assertEquals(videoThumbUrl, videos[0].artUrl)
        assertEquals(200_000L, videos[0].durationMs)
        assertFalse(videos[0].artist.contains("YouTube Music", ignoreCase = true))
    }

    @Test
    fun searchCategoryCacheKeyAndStaleRejectionWorkCorrectly() {
        val k1 = SearchCacheKey.of("  The Weeknd ", SearchCategory.ALBUMS)
        val k2 = SearchCacheKey.of("the weeknd", SearchCategory.ALBUMS)
        val k3 = SearchCacheKey.of("the weeknd", SearchCategory.PLAYLISTS)
        assertEquals(k1, k2)
        assertTrue(k1 != k3)

        assertTrue(isSearchResponseCurrent(5L, 5L, "the weeknd", "The Weeknd", SearchCategory.ALBUMS, SearchCategory.ALBUMS))
        assertFalse(isSearchResponseCurrent(6L, 5L, "the weeknd", "the weeknd", SearchCategory.ALBUMS, SearchCategory.ALBUMS))
        assertFalse(isSearchResponseCurrent(5L, 5L, "ed sheeran", "the weeknd", SearchCategory.ALBUMS, SearchCategory.ALBUMS))
        assertFalse(isSearchResponseCurrent(5L, 5L, "the weeknd", "the weeknd", SearchCategory.PLAYLISTS, SearchCategory.ALBUMS))
    }

    @Test
    fun searchCategoryLabelsMatchExpectedOrder() {
        assertEquals(
            listOf("Top Results", "Songs", "Artists", "Albums", "Playlists", "Music Videos"),
            SearchCategory.entries.map { it.label },
        )
    }

    @Test
    fun selectMaxVideoHeightCapsByNetworkAndNeverExceeds1080() {
        assertEquals(2160, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = true, isDataSaverEnabled = false, downstreamKbps = 50_000))
        assertEquals(2160, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = true, isDataSaverEnabled = false, downstreamKbps = 10_000))
        assertEquals(720, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = false, isDataSaverEnabled = false, downstreamKbps = 50_000))
        assertEquals(720, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = true, isDataSaverEnabled = false, downstreamKbps = 6_000))
        assertEquals(480, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = true, isDataSaverEnabled = true, downstreamKbps = 50_000))
        assertEquals(480, VideoStreamSelector.selectMaxVideoHeight(isUnmetered = false, isDataSaverEnabled = false, downstreamKbps = 1_500))
    }

    @Test
    fun selectBestVideoFormatPrefersSafeCodecWithinCapAndFallsBack() {
        val formats = listOf(
            ResolvedVideoFormat("u1080av1", 399, 1920, 1080, 24, 2_100_000, "video/mp4", "av01.0.08M.08", "IOS", "ua"),
            ResolvedVideoFormat("u1080h264", 137, 1920, 1080, 24, 4_300_000, "video/mp4", "avc1.640028", "IOS", "ua"),
            ResolvedVideoFormat("u720h264", 136, 1280, 720, 24, 1_500_000, "video/mp4", "avc1.4D401F", "IOS", "ua"),
            ResolvedVideoFormat("u360h264", 134, 640, 360, 24, 600_000, "video/mp4", "avc1.4D401E", "IOS", "ua"),
        )
        // Prefer H.264 over AV1 at 1080p cap.
        val pick1080 = VideoStreamSelector.selectBestVideoFormat(formats, maxHeight = 1080) { true }
        assertEquals(137, pick1080?.itag)
        // Respect 720p cap cleanly.
        val pick720 = VideoStreamSelector.selectBestVideoFormat(formats, maxHeight = 720) { true }
        assertEquals(136, pick720?.itag)
        // Skip unsupported AV1 cleanly.
        val onlyAv1And360 = listOf(formats[0], formats[3])
        val safePick = VideoStreamSelector.selectBestVideoFormat(onlyAv1And360, maxHeight = 1080) { !it.startsWith("av01") }
        assertEquals(134, safePick?.itag)
    }

    @Test
    fun preloadTargetSelectorSkipsPreferVideoTracks() {
        val videoTrack = Track(
            id = 10L,
            uriString = "",
            title = "Starboy (Official Video)",
            artist = "The Weeknd",
            album = "",
            durationMs = 273_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = "34Na4j8AVgA",
            isOnline = true,
            preferVideo = true,
        )
        val picked = com.mochy.android.playback.PreloadTargetSelector.selectNextTarget(
            repeatMode = com.mochy.android.playback.RepeatModeState.OFF,
            currentTrack = null,
            queue = listOf(videoTrack),
            queueIndex = -1,
            automixEnabled = false,
            automixTracks = emptyList(),
        )
        assertNull(picked)
    }

    @Test
    fun buildQualityOptionsFiltersDedupesSortsAndIncludesAutoAndAudioOnly() {
        val opts = com.mochy.android.online.VideoStreamSelector.buildQualityOptions(
            listOf(360, 2160, 720, 1080, 720, 1440, 480, 99),
        )
        assertEquals(
            listOf("Auto", "2160p", "1440p", "1080p", "720p", "480p", "360p", "Audio only"),
            opts.map { it.label },
        )
        assertTrue(opts.first().isAuto)
        assertTrue(opts.last().isAudioOnly)
        assertEquals(listOf(2160, 1440, 1080, 720, 480, 360), opts.mapNotNull { it.height })
    }

    @Test
    fun surfaceOwnershipGuardPreventsOldTextureFromClearingNewTexture() {
        // Newer surface (token 2) attached before older surface (token 1) detached -> MUST NOT clear.
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldClearSurface(currentOwnerToken = 2, detachingToken = 1))
        // Matching active owner -> safe to clear.
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.shouldClearSurface(currentOwnerToken = 2, detachingToken = 2))
        // Zero / unowned tokens never clear.
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldClearSurface(currentOwnerToken = 0, detachingToken = 0))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldClearSurface(currentOwnerToken = 0, detachingToken = 1))
    }

    @Test
    fun videoScrubberMathClampsFractionSeekAndRemainingSafely() {
        assertEquals(0f, com.mochy.android.ui.components.VideoScrubberMath.computeFraction(5_000L, 0L), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.VideoScrubberMath.computeFraction(-100L, 10_000L), 0.0001f)
        assertEquals(1f, com.mochy.android.ui.components.VideoScrubberMath.computeFraction(15_000L, 10_000L), 0.0001f)
        assertEquals(0.5f, com.mochy.android.ui.components.VideoScrubberMath.computeFraction(5_000L, 10_000L), 0.0001f)

        assertEquals(0L, com.mochy.android.ui.components.VideoScrubberMath.clampSeekTargetMs(Float.NaN, 10_000L))
        assertEquals(0L, com.mochy.android.ui.components.VideoScrubberMath.clampSeekTargetMs(-0.2f, 10_000L))
        assertEquals(10_000L, com.mochy.android.ui.components.VideoScrubberMath.clampSeekTargetMs(1.4f, 10_000L))
        assertEquals(0L, com.mochy.android.ui.components.VideoScrubberMath.clampSeekTargetMs(0.5f, 0L))

        assertEquals("0:00", com.mochy.android.ui.components.VideoScrubberMath.formatTimestamp(-500L))
        assertEquals("0:54", com.mochy.android.ui.components.VideoScrubberMath.formatTimestamp(54_000L))
        assertEquals("1:02:05", com.mochy.android.ui.components.VideoScrubberMath.formatTimestamp(3_725_000L))
        assertEquals("-0:00", com.mochy.android.ui.components.VideoScrubberMath.formatRemaining(50_000L, 0L))
        assertEquals("-0:00", com.mochy.android.ui.components.VideoScrubberMath.formatRemaining(60_000L, 50_000L))
        assertEquals("-2:48", com.mochy.android.ui.components.VideoScrubberMath.formatRemaining(54_000L, 222_000L))
    }

    @Test
    fun videoQualityBadgeAndSurfaceReadinessPreserveContinuity() {
        assertEquals("Auto • 720p", com.mochy.android.playback.VideoSurfaceOwnership.formatResolutionBadge(isAuto = true, resolutionLabel = "720p"))
        assertEquals("1080p", com.mochy.android.playback.VideoSurfaceOwnership.formatResolutionBadge(isAuto = false, resolutionLabel = "1080p"))
        assertEquals("Auto", com.mochy.android.playback.VideoSurfaceOwnership.formatResolutionBadge(isAuto = true, resolutionLabel = ""))

        val vState = com.mochy.android.playback.VideoPlaybackState(
            isVideoActive = true,
            activeTrackId = 42L,
            activeSurfaceToken = 5,
            renderedSurfaceToken = 4,
            resolutionLabel = "720p",
            aspectRatio = 16f / 9f,
            isFullscreen = true,
        )
        // New surface token 5 has NOT yet rendered a frame (only token 4 did) -> keeps cover visible!
        assertFalse(vState.isSurfaceReady(5))
        assertFalse(vState.isSurfaceReady(4))
        assertTrue(vState.copy(renderedSurfaceToken = 5).isSurfaceReady(5))
        // Toggling fullscreen keeps aspectRatio & resolutionLabel intact.
        val returned = vState.copy(isFullscreen = false)
        assertEquals("720p", returned.resolutionLabel)
        assertEquals(16f / 9f, returned.aspectRatio, 0.0001f)
    }

    @Test
    fun videoFormatBundleExpiryRespectsExpireParamAndSafetyMargin() {
        val sampleVideo = com.mochy.android.online.ResolvedVideoFormat(
            url = "https://example.invalid/videoplayback?itag=136&expire=2000",
            itag = 136,
            width = 1280,
            height = 720,
            fps = 24,
            bitrateBps = 1_500_000,
            mimeType = "video/mp4",
            codecs = "avc1.4D401F",
            client = "IOS",
            userAgent = "ua",
        )
        val sampleAudio = com.mochy.android.online.ResolvedStream(
            url = "https://example.invalid/videoplayback?itag=251&expire=2100",
            mimeType = "audio/webm",
            bitrateBps = 133_000,
            userAgent = "ua",
            durationMs = 200_000L,
            itag = 251,
            client = "VISIONOS",
        )
        val bundle = com.mochy.android.online.CachedVideoFormatBundle(
            videoId = "abc123",
            client = "IOS",
            videos = listOf(sampleVideo),
            activeAudio = sampleAudio,
            availableHeights = listOf(1080, 720, 480),
            resolvedAtMs = 1_000L,
        )
        assertEquals(2000L, com.mochy.android.online.VideoStreamSelector.extractUrlExpiryEpochSec(sampleVideo.url))
        assertNull(com.mochy.android.online.VideoStreamSelector.extractUrlExpiryEpochSec("https://example.invalid/noexpiry"))
        // 1880 -> 120s left (exact safety margin) => valid.
        assertTrue(com.mochy.android.online.VideoStreamSelector.isBundleUnexpired(bundle, nowEpochSec = 1880L, nowMs = 60_000L))
        // 1881 -> 119s left (< 120s safety margin) => expired.
        assertFalse(com.mochy.android.online.VideoStreamSelector.isBundleUnexpired(bundle, nowEpochSec = 1881L, nowMs = 60_000L))
        // Beyond maxAgeMs => expired even if expire= is far out.
        assertFalse(
            com.mochy.android.online.VideoStreamSelector.isBundleUnexpired(
                bundle,
                nowEpochSec = 1000L,
                nowMs = 1_000L + com.mochy.android.online.VideoStreamSelector.MAX_BUNDLE_AGE_MS + 1L,
            ),
        )
    }

    @Test
    fun videoControlsAutoHideRespectsAllBlockingStates() {
        // Idle playing + visible => eligible to auto-hide.
        assertTrue(
            com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(
                visible = true,
                isPlaying = true,
                isBuffering = false,
                isScrubbing = false,
                isQualitySheetOpen = false,
                isSwitchingQuality = false,
            ),
        )
        // Any blocking state keeps controls visible.
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(false, true, false, false, false, false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(true, false, false, false, false, false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(true, true, true, false, false, false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(true, true, false, true, false, false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(true, true, false, false, true, false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAutoHideVideoControls(true, true, false, false, false, true))
    }

    @Test
    fun videoTapToggleAndHiddenOverlayGuardsWorkCleanly() {
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.nextTapToggleState(false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.nextTapToggleState(true))
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.shouldAcceptHiddenOverlayClick(true))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldAcceptHiddenOverlayClick(false))
    }

    @Test
    fun videoRecoveryStateMachinePreservesVideoAndRejectsStaleGeneration() {
        // Stale error from previous track (gen 1 while active is gen 2) -> IGNORE_STALE.
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.IGNORE_STALE,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 2L,
                eventGeneration = 1L,
                retryCount = 0,
                maxRetries = 2,
            ),
        )
        // Matching generation with retries remaining -> RETRY_VIDEO.
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.RETRY_VIDEO,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 2L,
                eventGeneration = 2L,
                retryCount = 0,
                maxRetries = 2,
            ),
        )
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.RETRY_VIDEO,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 2L,
                eventGeneration = 2L,
                retryCount = 1,
                maxRetries = 2,
            ),
        )
        // Retries exhausted -> FALLBACK_AUDIO.
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.FALLBACK_AUDIO,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 2L,
                eventGeneration = 2L,
                retryCount = 2,
                maxRetries = 2,
            ),
        )
    }

    @Test
    fun shouldUseVideoSlotStaysTrueOnFrameZeroBeforeResolve() {
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseVideoSlot(preferVideo = true, userSelectedAudioOnly = false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseVideoSlot(preferVideo = true, userSelectedAudioOnly = true))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseVideoSlot(preferVideo = false, userSelectedAudioOnly = false))
    }

    @Test
    fun isHlsManifestOrSegmentUrlAndParserWorkCleanly() {
        assertTrue(
            com.mochy.android.playback.VideoSurfaceOwnership.isHlsManifestOrSegmentUrl(
                "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1/playlist/index.m3u8",
            ),
        )
        assertTrue(
            com.mochy.android.playback.VideoSurfaceOwnership.isHlsManifestOrSegmentUrl(
                "https://rr2.googlevideo.com/videoplayback/seg.ts?id=1",
            ),
        )
        assertFalse(
            com.mochy.android.playback.VideoSurfaceOwnership.isHlsManifestOrSegmentUrl(
                "https://rr2.googlevideo.com/videoplayback?itag=251&clen=4000000",
            ),
        )
        val manifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            https://example.invalid/360.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720
            https://example.invalid/720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
            https://example.invalid/1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160
            https://example.invalid/2160.m3u8
        """.trimIndent()
        val (heights, aspect) = com.mochy.android.online.VideoStreamSelector.parseHlsMasterInfo(manifest)
        assertEquals(listOf(2160, 1080, 720, 360), heights)
        assertEquals(16f / 9f, aspect, 0.001f)
    }

    @Test
    fun hlsFormatPillShowsRealAudioBitrateAndFallsBackWhenUnknown() {
        val hlsWithBitrate = Track(
            id = 20L,
            uriString = "https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8",
            title = "Save Your Tears",
            artist = "The Weeknd",
            album = "",
            durationMs = 249_000L,
            mimeType = "audio/mp4",
            bitrateBps = 129_492,
            sizeBytes = 0L,
            isOnline = true,
            preferVideo = true,
        )
        assertEquals("AAC • 129 kbps", FormatBadge.formatAudioBadge(hlsWithBitrate))

        val hlsUnknown = hlsWithBitrate.copy(bitrateBps = 0)
        assertEquals("Online • AAC", FormatBadge.formatAudioBadge(hlsUnknown))

        val normalOpus = hlsWithBitrate.copy(mimeType = "audio/webm", bitrateBps = 133_000, preferVideo = false)
        assertEquals("OPUS • 133 kbps", FormatBadge.formatAudioBadge(normalOpus))
    }

    @Test
    fun manualQualityPillNeverFlashesOldHeightDuringSegmentSwitch() {
        // Explicit 1080p chosen while ExoPlayer is still rendering 720p -> stays "1080p"!
        assertEquals(
            "1080p",
            com.mochy.android.playback.VideoSurfaceOwnership.formatPillLabel(
                isAuto = false,
                selectedHeight = 1080,
                activeHeight = 720,
                fallbackLabel = "720p",
                isSwitching = false,
                switchingTargetLabel = "",
            ),
        )
        // Switching label takes priority while switching.
        assertEquals(
            "1080p",
            com.mochy.android.playback.VideoSurfaceOwnership.formatPillLabel(
                isAuto = false,
                selectedHeight = 1080,
                activeHeight = 720,
                fallbackLabel = "720p",
                isSwitching = true,
                switchingTargetLabel = "1080p",
            ),
        )
        // Auto mode displays live active segment height.
        assertEquals(
            "Auto • 720p",
            com.mochy.android.playback.VideoSurfaceOwnership.formatPillLabel(
                isAuto = true,
                selectedHeight = null,
                activeHeight = 720,
                fallbackLabel = "144p",
                isSwitching = false,
                switchingTargetLabel = "",
            ),
        )
    }

    @Test
    fun hlsAudioBitrateParserExtractsHighestSgoapRendition() {
        val manifest = """
            #EXTM3U
            #EXT-X-MEDIA:URI="https://example.invalid/sgoap/clen%3D1519368%3Bdur%3D249.057%3Bitag%3D139/index.m3u8",TYPE=AUDIO,GROUP-ID="233",NAME="Default"
            #EXT-X-MEDIA:URI="https://example.invalid/sgoap/clen%3D4029881%3Bdur%3D248.964%3Bitag%3D140/index.m3u8",TYPE=AUDIO,GROUP-ID="234",NAME="Default"
        """.trimIndent()
        val bps = com.mochy.android.online.VideoStreamSelector.parseHlsBestAudioBitrateBps(manifest)
        // 4029881 * 8 / 248.964 ≈ 129492 bps (~129 kbps)
        assertTrue(bps in 128_000..131_000)
    }

    @Test
    fun revisitVideoTrackWithPopulatedUriAlwaysRoutesThroughVideoLauncher() {
        val resolvedVideoA = Track(
            id = 101L,
            uriString = "https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8",
            title = "Hong Kong",
            artist = "The Weeknd",
            album = "",
            durationMs = 240_000L,
            mimeType = "audio/mp4",
            bitrateBps = 129_000,
            sizeBytes = 0L,
            isOnline = true,
            ytVideoId = "hX9S94XsySk",
            preferVideo = true,
            musicVideoType = "MUSIC_VIDEO_TYPE_OMV",
        )
        val resolvedAudioB = resolvedVideoA.copy(
            id = 102L,
            ytVideoId = "uPD0QOGTmMI",
            title = "Die For You",
            preferVideo = false,
            mimeType = "audio/webm",
            bitrateBps = 133_000,
        )
        // Even with non-empty uriString, Video A MUST re-enter the online video launcher on Previous/History/Queue.
        assertTrue(com.mochy.android.ui.MochyViewModel.shouldRouteThroughOnlinePlayer(resolvedVideoA))
        assertFalse(com.mochy.android.ui.MochyViewModel.shouldAttemptOfficialAudioSwap(resolvedVideoA))
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseVideoSlot(preferVideo = resolvedVideoA.preferVideo, userSelectedAudioOnly = false))
        // Non-video audio track B with populated uriString keeps direct path & permits studio-audio swap when resolving.
        assertFalse(com.mochy.android.ui.MochyViewModel.shouldRouteThroughOnlinePlayer(resolvedAudioB))
        assertTrue(com.mochy.android.ui.MochyViewModel.shouldAttemptOfficialAudioSwap(resolvedAudioB))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseVideoSlot(preferVideo = resolvedAudioB.preferVideo, userSelectedAudioOnly = false))
        // Unresolved audio track still routes through online launcher.
        assertTrue(com.mochy.android.ui.MochyViewModel.shouldRouteThroughOnlinePlayer(resolvedAudioB.copy(uriString = "")))
    }

    @Test
    fun revisitVideoGenerationTokenRejectsStaleCallbacks() {
        // Sequence: Video A (gen 1) -> Track B (gen 2) -> Previous back to Video A (gen 3).
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.IGNORE_STALE,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 3L,
                eventGeneration = 1L,
                retryCount = 0,
            ),
        )
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.IGNORE_STALE,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 3L,
                eventGeneration = 2L,
                retryCount = 0,
            ),
        )
        assertEquals(
            com.mochy.android.playback.VideoRecoveryAction.RETRY_VIDEO,
            com.mochy.android.playback.VideoSurfaceOwnership.decideVideoRecovery(
                activeGeneration = 3L,
                eventGeneration = 3L,
                retryCount = 0,
            ),
        )
    }

    @Test
    fun videoQualitySheetAutoLabelPrefersLiveHeightOverStale144p() {
        assertEquals(
            "720p",
            com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                activeHeight = 720,
                fallbackLabel = "144p",
            ),
        )
        assertEquals(
            "1080p",
            com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                activeHeight = 1080,
                fallbackLabel = "720p",
            ),
        )
        assertEquals(
            "720p",
            com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                activeHeight = 0,
                fallbackLabel = "720p",
            ),
        )
        assertEquals(
            "",
            com.mochy.android.playback.VideoSurfaceOwnership.resolveAutoSheetLabel(
                activeHeight = 0,
                fallbackLabel = "",
            ),
        )
    }

    @Test
    fun videoQualityOptionsCapAt1080pAndPreloadSkipsVideoTracks() {
        val opts = VideoStreamSelector.buildQualityOptions(listOf(2160, 1440, 1080, 720, 480, 360))
        assertEquals(listOf("Auto", "2160p", "1440p", "1080p", "720p", "480p", "360p", "Audio only"), opts.map { it.label })

        val videoNext = Track(
            id = 201L,
            uriString = "",
            title = "Save Your Tears",
            artist = "The Weeknd",
            album = "",
            durationMs = 249_000L,
            mimeType = "",
            bitrateBps = 0,
            sizeBytes = 0L,
            isOnline = true,
            ytVideoId = "XXYlFuWEuKI",
            preferVideo = true,
        )
        assertNull(
            com.mochy.android.playback.PreloadTargetSelector.selectNextTarget(
                repeatMode = RepeatModeState.OFF,
                currentTrack = null,
                queue = listOf(videoNext.copy(id = 200L, ytVideoId = "hX9S94XsySk"), videoNext),
                queueIndex = 0,
                automixEnabled = false,
                automixTracks = emptyList(),
            ),
        )
    }

    @Test
    fun directVideoStopPreventsAsyncMediaControllerClearRace() {
        assertTrue(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseDirectVideoStop(preferVideo = true, hasDirectPlayer = true))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseDirectVideoStop(preferVideo = true, hasDirectPlayer = false))
        assertFalse(com.mochy.android.playback.VideoSurfaceOwnership.shouldUseDirectVideoStop(preferVideo = false, hasDirectPlayer = true))
    }

    private fun buildSyntheticFlacBytes(
        sampleRateHz: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSamples: Long,
        tags: Map<String, String> = emptyMap(),
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        // STREAMINFO block (type 0, length 34)
        val hasComments = tags.isNotEmpty()
        out.write(if (hasComments) 0x00 else 0x80)
        out.write(byteArrayOf(0, 0, 34))
        val si = ByteArray(34)
        si[10] = ((sampleRateHz ushr 12) and 0xFF).toByte()
        si[11] = ((sampleRateHz ushr 4) and 0xFF).toByte()
        val bpsMinus1 = (bitsPerSample - 1) and 0x1F
        val chMinus1 = (channels - 1) and 0x07
        si[12] = (((sampleRateHz and 0x0F) shl 4) or (chMinus1 shl 1) or ((bpsMinus1 ushr 4) and 0x01)).toByte()
        si[13] = (((bpsMinus1 and 0x0F) shl 4) or ((totalSamples ushr 32).toInt() and 0x0F)).toByte()
        si[14] = ((totalSamples ushr 24) and 0xFF).toByte()
        si[15] = ((totalSamples ushr 16) and 0xFF).toByte()
        si[16] = ((totalSamples ushr 8) and 0xFF).toByte()
        si[17] = (totalSamples and 0xFF).toByte()
        out.write(si)

        if (hasComments) {
            val vc = java.io.ByteArrayOutputStream()
            fun writeU32LE(v: Int) {
                vc.write(v and 0xFF)
                vc.write((v ushr 8) and 0xFF)
                vc.write((v ushr 16) and 0xFF)
                vc.write((v ushr 24) and 0xFF)
            }
            val vendor = "MochyTest".toByteArray(Charsets.UTF_8)
            writeU32LE(vendor.size)
            vc.write(vendor)
            writeU32LE(tags.size)
            for ((k, v) in tags) {
                val entry = "$k=$v".toByteArray(Charsets.UTF_8)
                writeU32LE(entry.size)
                vc.write(entry)
            }
            val vcBytes = vc.toByteArray()
            out.write(0x84) // last block + type 4 (VORBIS_COMMENT)
            out.write(byteArrayOf(((vcBytes.size ushr 16) and 0xFF).toByte(), ((vcBytes.size ushr 8) and 0xFF).toByte(), (vcBytes.size and 0xFF).toByte()))
            out.write(vcBytes)
        }
        return out.toByteArray()
    }

    @Test
    fun flacMetadataParserHandles16Bit441And24Bit96AndRejectsCorrupt() {
        val flac16 = buildSyntheticFlacBytes(
            sampleRateHz = 44_100,
            channels = 2,
            bitsPerSample = 16,
            totalSamples = 44_100L * 5L,
            tags = mapOf("TITLE" to "Test 16", "ARTIST" to "Synth Lab", "ALBUM" to "CD Master", "DATE" to "2024", "ISRC" to "USRC17607839"),
        )
        val parsed16 = com.mochy.android.data.FlacMetadataParser.parse(java.io.ByteArrayInputStream(flac16))
        assertNotNull(parsed16)
        assertEquals(44_100, parsed16!!.sampleRateHz)
        assertEquals(16, parsed16.bitsPerSample)
        assertEquals(2, parsed16.channels)
        assertEquals(5_000L, parsed16.durationMs)
        assertEquals("Test 16", parsed16.title)
        assertEquals("Synth Lab", parsed16.artist)
        assertEquals("CD Master", parsed16.album)
        assertEquals(2024, parsed16.year)
        assertEquals("USRC17607839", parsed16.isrc)

        val flac24 = buildSyntheticFlacBytes(
            sampleRateHz = 96_000,
            channels = 2,
            bitsPerSample = 24,
            totalSamples = 96_000L * 10L,
        )
        val parsed24 = com.mochy.android.data.FlacMetadataParser.parse(java.io.ByteArrayInputStream(flac24))
        assertNotNull(parsed24)
        assertEquals(96_000, parsed24!!.sampleRateHz)
        assertEquals(24, parsed24.bitsPerSample)
        assertEquals(10_000L, parsed24.durationMs)

        // Corrupt magic rejected cleanly.
        assertNull(com.mochy.android.data.FlacMetadataParser.parse(java.io.ByteArrayInputStream("NOTFLAC".toByteArray())))
        assertNull(com.mochy.android.data.FlacMetadataParser.parseStreamInfoHeader(byteArrayOf(0, 1, 2)))
    }

    @Test
    fun formatBadgeFormatsLocalAndRemoteFlacAndKeepsOpusAndAac() {
        val base = Track(
            id = 301L,
            uriString = "https://server.example/rest/stream?id=1&format=raw",
            title = "Studio Master",
            artist = "Artist",
            album = "Album",
            durationMs = 200_000L,
            mimeType = "audio/flac",
            sizeBytes = 0L,
            sampleRateHz = 96_000,
            bitsPerSample = 24,
            filePath = "1.flac",
            isOnline = true,
        )
        assertEquals("FLAC • 24-bit / 96 kHz", FormatBadge.formatAudioBadge(base))
        assertTrue(FormatBadge.isHiResFlac(base))

        val cdFlac = base.copy(sampleRateHz = 44_100, bitsPerSample = 16, isOnline = false)
        assertEquals("FLAC • 16-bit / 44.1 kHz", FormatBadge.formatAudioBadge(cdFlac))
        assertFalse(FormatBadge.isHiResFlac(cdFlac))

        val opus = base.copy(mimeType = "audio/webm", filePath = "", sampleRateHz = 48_000, bitsPerSample = 0, bitrateBps = 133_000)
        assertEquals("OPUS • 133 kbps", FormatBadge.formatAudioBadge(opus))
        val aac = base.copy(mimeType = "audio/mp4", filePath = "", sampleRateHz = 44_100, bitsPerSample = 0, bitrateBps = 129_000)
        assertEquals("AAC • 129 kbps", FormatBadge.formatAudioBadge(aac))
    }

    @Test
    fun openSubsonicAuthRulesRawStreamRedactionAndParsing() {
        val apiKeyCfg = com.mochy.android.lossless.OpenSubsonicConfig(
            serverUrl = "https://music.example.org/",
            authMode = com.mochy.android.lossless.OpenSubsonicAuthMode.API_KEY,
            username = "ignoredUser",
            apiKey = "nds_secret_key_123",
        )
        val apiUrl = com.mochy.android.lossless.OpenSubsonicSource.buildStreamUrl(apiKeyCfg, "song-42")!!
        assertTrue(apiUrl.contains("apiKey=nds_secret_key_123"))
        assertTrue(apiUrl.contains("c=MochyAndroid"))
        assertTrue(apiUrl.contains("format=raw"))
        assertFalse(apiUrl.contains("maxBitRate"))
        assertFalse(apiUrl.contains("&u="))
        assertFalse(apiUrl.contains("&t="))
        assertFalse(apiUrl.contains("&s="))
        assertFalse(apiUrl.contains("&p="))

        val tokenCfg = com.mochy.android.lossless.OpenSubsonicConfig(
            serverUrl = "https://music.example.org",
            authMode = com.mochy.android.lossless.OpenSubsonicAuthMode.TOKEN_SALT,
            username = "alice",
            secret = "topsecret",
            apiKey = "nds_should_not_appear",
        )
        val tokenUrl = com.mochy.android.lossless.OpenSubsonicSource.buildStreamUrl(tokenCfg, "song-42", saltOverride = "abcdef12")!!
        assertTrue(tokenUrl.contains("u=alice"))
        assertTrue(tokenUrl.contains("s=abcdef12"))
        assertTrue(tokenUrl.contains("t=${com.mochy.android.lossless.OpenSubsonicSource.md5Hex("topsecretabcdef12")}"))
        assertFalse(tokenUrl.contains("apiKey="))
        assertFalse(tokenUrl.contains("&p="))
        assertTrue(tokenUrl.contains("format=raw"))
        assertFalse(tokenUrl.contains("maxBitRate"))

        // Redaction strips all credential params.
        val redacted = com.mochy.android.lossless.OpenSubsonicSource.redactSecrets("$apiUrl&t=abc&p=xyz&s=123")
        assertFalse(redacted.contains("nds_secret_key_123"))
        assertFalse(redacted.contains("=abc"))
        assertFalse(redacted.contains("=xyz"))
        assertFalse(redacted.contains("=123"))
        assertTrue(redacted.contains("REDACTED"))

        // HTTP rejected unless allowInsecureHttp is enabled.
        assertFalse(com.mochy.android.lossless.LosslessSettingsStore.isServerUrlAllowed("http://192.168.1.5:4533", allowInsecureHttp = false))
        assertTrue(com.mochy.android.lossless.LosslessSettingsStore.isServerUrlAllowed("http://192.168.1.5:4533", allowInsecureHttp = true))
        assertTrue(com.mochy.android.lossless.LosslessSettingsStore.isServerUrlAllowed("https://music.example.org", allowInsecureHttp = false))

        // Error 40/43/44/70 never auto-retry.
        assertFalse(com.mochy.android.lossless.OpenSubsonicSource.shouldRetrySubsonicError(40))
        assertFalse(com.mochy.android.lossless.OpenSubsonicSource.shouldRetrySubsonicError(43))
        assertFalse(com.mochy.android.lossless.OpenSubsonicSource.shouldRetrySubsonicError(44))
        assertFalse(com.mochy.android.lossless.OpenSubsonicSource.shouldRetrySubsonicError(70))
        assertTrue(com.mochy.android.lossless.OpenSubsonicSource.shouldRetrySubsonicError(500))

        // Child JSON parsing preserves bitDepth, samplingRate, isrc, coverArt.
        val childJson = org.json.JSONObject(
            """{"id":"s1","title":"Song One","artist":"Artist","album":"Album","duration":200,"contentType":"audio/flac","bitDepth":24,"samplingRate":96000,"channelCount":2,"isrc":"GBAYE0000123","coverArt":"al-99"}""",
        )
        val parsed = com.mochy.android.lossless.OpenSubsonicSource.parseChildTrack(childJson, apiKeyCfg)!!
        assertEquals(24, parsed.bitDepth)
        assertEquals(96_000, parsed.sampleRateHz)
        assertEquals("GBAYE0000123", parsed.isrc)
        assertEquals("al-99", parsed.coverArtId)
        assertTrue(parsed.artUrl.contains("getCoverArt"))
        assertTrue(parsed.artUrl.contains("id=al-99"))
    }

    @Test
    fun internetArchiveParsesFlacPrefersOverMp3SkipsRestrictedAndEncodes() {
        val searchJson = """
            {"response":{"docs":[
              {"identifier":"open-concert-2024","title":"Open Concert","creator":"Public Ensemble","year":2024,"collection":["audio"]},
              {"identifier":"locked-item","title":"Restricted","creator":"Locked","collection":["inlibrary","audio"]}
            ]}}
        """.trimIndent()
        val results = com.mochy.android.lossless.InternetArchiveSource.parseSearchResults(searchJson)
        assertEquals(1, results.size)
        assertEquals("open-concert-2024", results[0].sourceId)

        val metaJson = """
            {"metadata":{"title":"Open Concert","creator":"Public Ensemble","year":"2024"},
             "files":[
               {"name":"01 Intro (Live).mp3","format":"VBR MP3","length":"03:20"},
               {"name":"01 Intro (Live).flac","format":"24bit Flac","title":"Intro Live","length":"200.5","size":"24500000"},
               {"name":"02 Private.flac","format":"Flac","private":"true","length":"120"}
             ]}
        """.trimIndent()
        val tracks = com.mochy.android.lossless.InternetArchiveSource.parseItemMetadata("open-concert-2024", metaJson)
        assertEquals(1, tracks.size)
        assertEquals("Intro Live", tracks[0].title)
        assertEquals(200_500L, tracks[0].durationMs)
        assertEquals(
            "https://archive.org/download/open-concert-2024/01%20Intro%20%28Live%29.flac",
            tracks[0].streamUrl,
        )

        val restrictedMeta = """{"metadata":{"access-restricted-item":"true"},"files":[{"name":"a.flac","format":"Flac"}]}"""
        assertTrue(com.mochy.android.lossless.InternetArchiveSource.parseItemMetadata("locked-item", restrictedMeta).isEmpty())
    }

    @Test
    fun losslessSourceResolverEnforcesPriorityIsrcVideoAndWifiGuardrails() = kotlinx.coroutines.runBlocking {
        val online = Track(
            id = 400L,
            uriString = "",
            title = "Die For You",
            artist = "The Weeknd",
            album = "Starboy",
            durationMs = 260_000L,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            isOnline = true,
            ytVideoId = "QLCpqdqeoII",
            isrc = "USUG11600988",
        )
        val localFlac = online.copy(
            id = 1L,
            uriString = "content://media/external/audio/media/1",
            mimeType = "audio/flac",
            filePath = "/storage/emulated/0/Music/die.flac",
            isOnline = false,
            bitsPerSample = 24,
            sampleRateHz = 96_000,
        )
        val subCfg = com.mochy.android.lossless.OpenSubsonicConfig(
            serverUrl = "https://nav.example.org",
            authMode = com.mochy.android.lossless.OpenSubsonicAuthMode.API_KEY,
            apiKey = "nds_test",
        )
        val subsonic = com.mochy.android.lossless.OpenSubsonicSource(
            configProvider = { subCfg },
            httpGet = { _, _ ->
                200 to """{"subsonic-response":{"status":"ok","searchResult3":{"song":[
                    {"id":"sub-1","title":"Die For You","artist":"The Weeknd","duration":260,"contentType":"audio/flac","bitDepth":16,"samplingRate":44100,"isrc":"USUG11600988"}
                ]}}}"""
            },
        )
        // 1) Local .flac beats OpenSubsonic.
        val rLocal = com.mochy.android.lossless.LosslessSourceResolver(subsonic, { true }, { true }, { false })
            .resolve(online, listOf(localFlac))
        assertTrue(rLocal is com.mochy.android.lossless.LosslessResolution.LocalMatch)

        // 2) preferVideo = true strictly skips ALL swaps.
        val rVideo = com.mochy.android.lossless.LosslessSourceResolver(subsonic, { true }, { false }, { false })
            .resolve(online.copy(preferVideo = true), listOf(localFlac))
        assertTrue(rVideo is com.mochy.android.lossless.LosslessResolution.None)

        // 3) Metered + wifiOnly = true skips OpenSubsonic.
        val rMetered = com.mochy.android.lossless.LosslessSourceResolver(subsonic, { false }, { true }, { true })
            .resolve(online, emptyList())
        assertTrue(rMetered is com.mochy.android.lossless.LosslessResolution.None)

        // 4) Unmetered + no local matches OpenSubsonic via ISRC.
        val rSub = com.mochy.android.lossless.LosslessSourceResolver(subsonic, { false }, { true }, { false })
            .resolve(online, emptyList())
        assertTrue(rSub is com.mochy.android.lossless.LosslessResolution.RemoteMatch)
        assertEquals("sub-1", (rSub as com.mochy.android.lossless.LosslessResolution.RemoteMatch).losslessTrack.sourceId)
    }

    @Test
    fun usbDacMixerHelperSelectsBitPerfectMatchingRateAndBitDepth() {
        val candidates = listOf(
            com.mochy.android.playback.MixerAttributeCandidate(48_000, android.media.AudioFormat.ENCODING_PCM_16BIT, android.media.AudioFormat.CHANNEL_OUT_STEREO, 0),
            com.mochy.android.playback.MixerAttributeCandidate(96_000, android.media.AudioFormat.ENCODING_PCM_16BIT, android.media.AudioFormat.CHANNEL_OUT_STEREO, 1),
            com.mochy.android.playback.MixerAttributeCandidate(96_000, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, android.media.AudioFormat.CHANNEL_OUT_STEREO, 1),
        )
        val picked = com.mochy.android.playback.UsbDacMixerHelper.selectBitPerfectMixerAttributes(
            candidates,
            targetSampleRateHz = 96_000,
            targetBitDepth = 24,
        )
        assertNotNull(picked)
        assertEquals(96_000, picked!!.sampleRateHz)
        assertEquals(android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, picked.encoding)
        assertNull(
            com.mochy.android.playback.UsbDacMixerHelper.selectBitPerfectMixerAttributes(
                candidates,
                targetSampleRateHz = 192_000,
                targetBitDepth = 24,
            ),
        )
    }

    @Test
    fun ttmlPrettyPrintNewlineJoinsSplitWordWhileInlineSpaceSplits() {
        val xml = """
            <tt><body><div>
              <p begin="00:01.000" end="00:04.000">
                <span begin="00:01.000" end="00:01.500">Good</span>
                <span begin="00:01.500" end="00:02.200">bye</span>
              </p>
              <p begin="00:05.000" end="00:07.000">
                <span begin="00:05.000" end="00:05.600">Hello</span> <span begin="00:05.600" end="00:06.400">world</span>
              </p>
            </div></body></tt>
        """.trimIndent()

        // Both DOM walk and regex fallback must behave identically.
        for (parsed in listOf(LrcParser.parseTtml(xml, "TTML"), LrcParser.parseTtmlFallbackRegex(xml, "TTML"))) {
            assertEquals(2, parsed.lines.size)
            assertEquals("Goodbye", parsed.lines[0].text)
            assertEquals(1, parsed.lines[0].wordGroups.size)
            assertEquals(2, parsed.lines[0].wordGroups[0].syllables.size)

            assertEquals("Hello world", parsed.lines[1].text)
            assertEquals(2, parsed.lines[1].wordGroups.size)
            assertEquals("Hello ", parsed.lines[1].wordGroups[0].syllables[0].text)
            assertEquals("world", parsed.lines[1].wordGroups[1].syllables[0].text)
        }
    }

    @Test
    fun flatBaselineWideFeatherAndDiffusedBloomEnvelope() {
        // Locked flat baseline: zero vertical lift/displacement across all durations & progress.
        assertEquals(0f, com.mochy.android.ui.components.WORD_LIFT_MAX_DP, 0.0001f)
        for (p in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            assertEquals(0f, com.mochy.android.ui.components.computeWordLiftDp(p, 150.0, true), 0.0001f)
            assertEquals(0f, com.mochy.android.ui.components.computeWordLiftDp(p, 1_100.0, true), 0.0001f)
        }

        // Envelope endpoints are strictly exact 0.
        assertEquals(0f, com.mochy.android.ui.components.computeWordEnvelope(0f, 300.0), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.computeWordEnvelope(1f, 300.0), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.computeWordEnvelope(0f, 1_200.0), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.computeWordEnvelope(1f, 1_200.0), 0.0001f)

        // Short word (< 750 ms): C1-smooth zero-slope sin^2(pi * p).
        assertEquals(1.0f, com.mochy.android.ui.components.computeWordEnvelope(0.5f, 400.0), 0.001f)
        assertEquals(0.5f, com.mochy.android.ui.components.computeWordEnvelope(0.25f, 400.0), 0.001f)
        assertEquals(0.5f, com.mochy.android.ui.components.computeWordEnvelope(0.75f, 400.0), 0.001f)

        // Held word (>= 750 ms): C2 attack (0..0.26), flat sustained plateau (0.26..0.74), release (0.74..1.0).
        assertEquals(1f, com.mochy.android.ui.components.computeWordEnvelope(0.30f, 1_200.0), 0.0001f)
        assertEquals(1f, com.mochy.android.ui.components.computeWordEnvelope(0.50f, 1_200.0), 0.0001f)
        assertEquals(1f, com.mochy.android.ui.components.computeWordEnvelope(0.70f, 1_200.0), 0.0001f)

        // Whole-word continuous sweep maps real syllable timestamps onto prefix width breakpoints.
        val syls = listOf(LyricWord("Good", 1_000L, 1_500L), LyricWord("bye", 1_500L, 2_500L))
        val widths = floatArrayOf(0f, 0.6f, 1f)
        assertEquals(0f, com.mochy.android.ui.components.computeWholeWordSweep(true, 900.0, syls, widths), 0.0001f)
        assertEquals(0.3f, com.mochy.android.ui.components.computeWholeWordSweep(true, 1_250.0, syls, widths), 0.001f)
        assertEquals(0.6f, com.mochy.android.ui.components.computeWholeWordSweep(true, 1_500.0, syls, widths), 0.001f)
        assertEquals(0.8f, com.mochy.android.ui.components.computeWholeWordSweep(true, 2_000.0, syls, widths), 0.001f)
        assertEquals(1f, com.mochy.android.ui.components.computeWholeWordSweep(true, 2_600.0, syls, widths), 0.0001f)

        // Wide font-proportional feather spans ~1.20x fontSize on medium/held words ("Why", "above?")
        // and stays clamped smoothly on short connectors ("do").
        val fDo = com.mochy.android.ui.components.computeSweepFeather(spanWidthPx = 48f, fontPx = 42f)
        val fWhy = com.mochy.android.ui.components.computeSweepFeather(spanWidthPx = 84f, fontPx = 42f)
        val fAbove = com.mochy.android.ui.components.computeSweepFeather(spanWidthPx = 140f, fontPx = 42f)
        assertEquals(0.46f, fDo, 0.001f)
        assertEquals(50.4f, 2f * fWhy * 84f, 0.5f)
        assertEquals(50.4f, 2f * fAbove * 140f, 0.5f)

        // Soft diffused bloom peaks higher on held words than quick connectors, returning to exact 0 at sweep = 0 / 1.
        val shortBloom = com.mochy.android.ui.components.computeWholeWordBloom(SyllableVisualState.ACTIVE, 0.5f, 150.0, highQuality = true, glowScale = 0.78f)
        val heldBloom = com.mochy.android.ui.components.computeWholeWordBloom(SyllableVisualState.ACTIVE, 0.5f, 1_100.0, highQuality = true, glowScale = 0.78f)
        assertTrue(shortBloom > 0f && shortBloom < 0.6f)
        assertTrue(heldBloom > shortBloom * 2.5f)
        assertEquals(0f, com.mochy.android.ui.components.computeWholeWordBloom(SyllableVisualState.ACTIVE, 0f, 1_100.0, highQuality = true), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.computeWholeWordBloom(SyllableVisualState.ACTIVE, 1f, 1_100.0, highQuality = true), 0.0001f)
        assertEquals(0f, com.mochy.android.ui.components.computeWholeWordBloom(SyllableVisualState.PAST, 0.5f, 1_100.0, highQuality = true), 0.0001f)

        // Larger font metrics and near-flat active scale remain intact.
        val phone = computeLyricsLayoutMetrics(393f, 852f, fontScale = 1.0f)
        assertTrue(phone.mainFontSp in 34f..45f)
        assertEquals(1.015f, phone.activeScale, 0.0001f)
        assertEquals(1.00f, phone.inactiveScale, 0.0001f)
    }

    @Test
    fun wordElevationSmoothC2ReleaseTailAndPreferredGlowLocked() {
        // Preferred glow constant remains locked at 1.05f.
        assertEquals(1.05f, com.mochy.android.ui.components.WHOLE_WORD_BLOOM_AMOUNT, 0.0001f)
        // Exact dual-layer rest budget sum: 0.70 + 0.45 == 1.15dp.
        assertEquals(
            com.mochy.android.ui.components.SUNG_REST_LIFT_DP,
            com.mochy.android.ui.components.WORD_REST_LIFT_DP + com.mochy.android.ui.components.LETTER_REST_LIFT_DP,
            0.0001f,
        )
        assertEquals(1.15f, com.mochy.android.ui.components.SUNG_REST_LIFT_DP, 0.0001f)
        assertEquals(0.70f, com.mochy.android.ui.components.WORD_REST_LIFT_DP, 0.0001f)
        assertEquals(0.45f, com.mochy.android.ui.components.LETTER_REST_LIFT_DP, 0.0001f)
        assertEquals(2000.0, com.mochy.android.ui.components.EMPHASIS_START_MS, 0.0001)
        assertEquals(2700.0, com.mochy.android.ui.components.EMPHASIS_FULL_MS, 0.0001)
        assertEquals(0.30f, com.mochy.android.ui.components.WORD_EXTRA_LIFT_DP, 0.0001f)
        assertEquals(1.20f, com.mochy.android.ui.components.LETTER_EXTRA_LIFT_DP, 0.0001f)
        assertEquals(0.007f, com.mochy.android.ui.components.WORD_PULSE_SCALE_DELTA, 0.0001f)
        assertEquals(0.030f, com.mochy.android.ui.components.LETTER_PULSE_SCALE_DELTA, 0.0001f)

        assertEquals(2100.0, com.mochy.android.ui.components.WORD_ELEVATION_RELEASE_TAIL_MS, 0.0001)

        // Normal phrasing words up to 2000 ms (including "does" ~1500ms and "beating?" ~1900ms):
        // zero extra pulse, exact scale == 1.000f throughout, calm one-way lift 0 -> 1.15dp, parked forever.
        for (dur in listOf(400.0, 650.0, 950.0, 1_500.0, 1_900.0, 2_000.0)) {
            val s = 1_000.0
            val e = s + dur
            assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f), com.mochy.android.ui.components.computeWordMotion(s - 50.0, s, e))
            assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f), com.mochy.android.ui.components.computeWordMotion(s, s, e))
            val endRise = s + (dur * 1.55).coerceIn(580.0, 1650.0)
            var prevLift = 0f
            for (frac in listOf(0.15, 0.35, 0.5, 0.75, 0.9, 1.0)) {
                val m = com.mochy.android.ui.components.computeWordMotion(s + (endRise - s) * frac, s, e)
                assertTrue("normal dur=$dur frac=$frac lift=${m.liftDp} < $prevLift", m.liftDp >= prevLift)
                assertEquals(1f, m.scale, 0.0001f)
                prevLift = m.liftDp
            }
            assertEquals(1.15f, prevLift, 0.0001f)
            assertTrue("normal settle inside 1700ms tail", endRise < e + 1_700.0)
            for (dt in listOf(600.0, 1_700.0, 10_000.0)) {
                val after = com.mochy.android.ui.components.computeWordMotion(e + dt, s, e)
                assertEquals(1.15f, after.liftDp, 0.0001f)
                assertEquals(1f, after.scale, 0.0001f)
            }
        }

        // Mid-emphasis word (2350 ms): partial smooth emphasis (0 < w < 1), holds strictly inside bounds.
        val midDur = 2_350.0
        val midStart = 1_500.0
        val midEnd = midStart + midDur
        val midAllUp = midEnd
        val midReleaseEnd = com.mochy.android.ui.components.computeWordHoldReleaseEndMs(midStart, midEnd, midAllUp)
        val midHold = com.mochy.android.ui.components.computeWordMotion(midAllUp, midStart, midEnd, midAllUp, midReleaseEnd)
        assertTrue("mid-hold peak lift (${midHold.liftDp}) strictly between 1.15 and 2.65", midHold.liftDp > 1.15f && midHold.liftDp < 2.65f)
        assertTrue("mid-hold peak scale (${midHold.scale}) strictly between 1.00 and 1.038", midHold.scale > 1.00f && midHold.scale < 1.038f)
        val midSettle = com.mochy.android.ui.components.computeWordLayerSettleEndMs(midStart, midEnd, midAllUp)
        assertTrue("midSettle ($midSettle) strictly inside midEnd + 1700ms", midSettle < midEnd + 1_700.0)
        assertEquals(1.15f, com.mochy.android.ui.components.computeWordMotion(midSettle, midStart, midEnd, midAllUp, midReleaseEnd).liftDp, 0.0001f)
        assertEquals(1f, com.mochy.android.ui.components.computeWordMotion(midSettle, midStart, midEnd, midAllUp, midReleaseEnd).scale, 0.0001f)

        // Combined fallback motion on long held word ("cry?" ~3050 ms):
        // rises cleanly in 450..950 ms to peak (2.65dp, 1.007*1.030), holds flat until allUpMs == wordEndMs,
        // then releases C2-smoothly over 750..1250 ms to rest.
        val longDur = 3_050.0
        val longStart = 2_000.0
        val longEnd = longStart + longDur
        val longAllUp = longEnd
        val longReleaseEnd = com.mochy.android.ui.components.computeWordHoldReleaseEndMs(longStart, longEnd, longAllUp)
        val wordRiseDone = longStart + minOf((longDur * 0.35).coerceIn(450.0, 950.0), longDur)
        assertEquals(longStart + 950.0, wordRiseDone, 0.0001)
        assertEquals(longEnd + (longDur * 0.34).coerceIn(750.0, 1_250.0), longReleaseEnd, 0.0001)

        val atRiseDone = com.mochy.android.ui.components.computeWordMotion(wordRiseDone, longStart, longEnd, longAllUp, longReleaseEnd)
        val atAllUp = com.mochy.android.ui.components.computeWordMotion(longAllUp, longStart, longEnd, longAllUp, longReleaseEnd)
        assertEquals(2.65f, atRiseDone.liftDp, 0.0005f)
        assertEquals(1.007f * 1.030f, atRiseDone.scale, 0.0005f)
        assertEquals(2.65f, atAllUp.liftDp, 0.0005f)
        assertEquals(1.007f * 1.030f, atAllUp.scale, 0.0005f)

        // Strictly falling during unified release (allUpMs -> releaseEndMs).
        var prevDown = atAllUp.scale
        for (frac in listOf(0.15, 0.35, 0.5, 0.7, 0.85, 1.0)) {
            val pos = longAllUp + (longReleaseEnd - longAllUp) * frac
            val m = com.mochy.android.ui.components.computeWordMotion(pos, longStart, longEnd, longAllUp, longReleaseEnd)
            assertTrue("expected monotonic release descent at frac=$frac: ${m.scale} >= $prevDown", m.scale < prevDown)
            prevDown = m.scale
        }
        assertEquals(1f, prevDown, 0.0001f)

        val settleEnd = com.mochy.android.ui.components.computeWordLayerSettleEndMs(longStart, longEnd, longAllUp)
        assertTrue("settleEnd ($settleEnd) strictly inside wordEnd + 1700ms (${longEnd + 1_700.0})", settleEnd < longEnd + 1_700.0)
        assertEquals(1.15f, com.mochy.android.ui.components.computeWordMotion(settleEnd, longStart, longEnd, longAllUp, longReleaseEnd).liftDp, 0.0001f)
        assertEquals(1f, com.mochy.android.ui.components.computeWordMotion(settleEnd, longStart, longEnd, longAllUp, longReleaseEnd).scale, 0.0001f)
        assertEquals(2.65f, com.mochy.android.ui.components.computeWordElevationDp(longAllUp, longStart, longEnd), 0.0005f)
        assertEquals(1.15f, com.mochy.android.ui.components.computeWordElevationDp(settleEnd + 500.0, longStart, longEnd), 0.0001f)

        // Smooth continuity across start, riseDone, allUpMs (wordEndMs), and settleEnd.
        for (boundary in listOf(longStart, wordRiseDone, longEnd, settleEnd)) {
            val before = com.mochy.android.ui.components.computeWordMotion(boundary - 0.5, longStart, longEnd, longAllUp, longReleaseEnd)
            val at = com.mochy.android.ui.components.computeWordMotion(boundary, longStart, longEnd, longAllUp, longReleaseEnd)
            val after = com.mochy.android.ui.components.computeWordMotion(boundary + 0.5, longStart, longEnd, longAllUp, longReleaseEnd)
            assertTrue("combined lift jump at $boundary: ${before.liftDp} -> ${at.liftDp} -> ${after.liftDp}",
                kotlin.math.abs(at.liftDp - before.liftDp) < 0.01f && kotlin.math.abs(after.liftDp - at.liftDp) < 0.01f)
            assertTrue("combined scale jump at $boundary: ${before.scale} -> ${at.scale} -> ${after.scale}",
                kotlin.math.abs(at.scale - before.scale) < 0.002f && kotlin.math.abs(after.scale - at.scale) < 0.002f)
        }
    }

    @Test
    fun letterWaveStaggersSmoothlyAndSettlesFlushAtSungRest() {
        // Normal words up to 2000 ms ("does" ~1500ms, "beating?" ~1900ms):
        // word parks at (0.70, 1f), every letter parks at (0.45, 1f), combined == (1.15, 1f), zero scale pulse.
        for (dur in listOf(400.0, 650.0, 950.0, 1_500.0, 1_900.0, 2_000.0)) {
            val sStart = 3_000.0
            val sEnd = sStart + dur
            assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f),
                com.mochy.android.ui.components.computeWordLayerMotion(sStart, sStart, sEnd))
            val cDur = dur / 4.0
            for (i in 0 until 4) {
                val cs = sStart + i * cDur
                val ce = cs + cDur
                assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f),
                    com.mochy.android.ui.components.computeLetterLayerMotion(sStart, sStart, sEnd, cs, ce))
                var prev = 0f
                for (t in 0..(dur.toInt() + 1_400) step 50) {
                    val m = com.mochy.android.ui.components.computeLetterLayerMotion(sStart + t, sStart, sEnd, cs, ce)
                    assertTrue("normal dur=$dur letter $i dipped at +$t: ${m.liftDp} < $prev", m.liftDp >= prev)
                    assertEquals("normal dur=$dur letter $i magnified at +$t", 1f, m.scale, 0.0001f)
                    prev = m.liftDp
                }
                val wParked = com.mochy.android.ui.components.computeWordLayerMotion(sEnd + 5_000.0, sStart, sEnd)
                val lParked = com.mochy.android.ui.components.computeLetterLayerMotion(sEnd + 5_000.0, sStart, sEnd, cs, ce)
                assertEquals(0.70f, wParked.liftDp, 0.0001f)
                assertEquals(1f, wParked.scale, 0.0001f)
                assertEquals(0.45f, lParked.liftDp, 0.0001f)
                assertEquals(1f, lParked.scale, 0.0001f)
                assertEquals(1.15f, wParked.liftDp + lParked.liftDp, 0.0001f)
            }
        }

        // Long held word ("cry?", 3050 ms, 4 letters):
        // Each letter rises smoothly with C2 cosine-tapered glide (950ms min floor, bounded 2.00x/+500ms stretch,
        // capped at wordEndMs + 650ms), holds flat until allUpMs = max(wordEndMs, maxCharTraceEndMs),
        // then ALL letters + word release together in exact unison!
        val wStart = 1_000.0
        val wDur = 3_050.0
        val wEnd = wStart + wDur
        val charCount = 4
        val charDur = wDur / charCount // 762.5 ms each
        val charStarts = DoubleArray(charCount) { i -> wStart + i * charDur }
        val charEnds = DoubleArray(charCount) { i -> wStart + (i + 1) * charDur }
        fun expectedTraceEnd(cs: Double, ce: Double): Double {
            val cd = (ce - cs).coerceAtLeast(1.0)
            val extra = (cd * 1.00).coerceAtMost(500.0)
            return minOf(cs + maxOf(cd + extra, 950.0), wEnd + 650.0)
        }
        val c0DoneMs = expectedTraceEnd(charStarts[0], charEnds[0]) // wStart + 1262.5 ms
        val allUpMs = maxOf(wEnd, (0 until charCount).maxOf { expectedTraceEnd(charStarts[it], charEnds[it]) }) // wEnd + 500.0 ms
        val releaseEndMs = com.mochy.android.ui.components.computeWordHoldReleaseEndMs(wStart, wEnd, allUpMs)
        assertEquals(wStart + 1_262.5, c0DoneMs, 0.0001)
        assertEquals(wEnd + 500.0, allUpMs, 0.0001)
        assertEquals(allUpMs + (wDur * 0.34).coerceIn(750.0, 1_250.0), releaseEndMs, 0.0001)
        assertTrue("releaseEndMs ($releaseEndMs) strictly inside wordEnd + 2100ms", releaseEndMs < wEnd + 2_100.0)

        // Unsung rest (0f, 1f) on both layers at posMs <= wordStartMs.
        assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f),
            com.mochy.android.ui.components.computeWordLayerMotion(wStart - 20.0, wStart, wEnd, allUpMs, releaseEndMs))
        assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f),
            com.mochy.android.ui.components.computeWordLayerMotion(wStart, wStart, wEnd, allUpMs, releaseEndMs))
        for (i in 0 until charCount) {
            assertEquals(com.mochy.android.ui.components.WordMotion(0f, 1f),
                com.mochy.android.ui.components.computeLetterLayerMotion(wStart, wStart, wEnd, charStarts[i], charEnds[i], allUpMs, releaseEndMs))
        }

        // C2 cosine-tapered glide check on letter 0 at u=0.25, u=0.5, u=0.75 (max velocity 1.500x, F(u)+F(1-u)=1).
        val c0Q1 = com.mochy.android.ui.components.computeLetterLayerMotion(
            charStarts[0] + (c0DoneMs - charStarts[0]) * 0.25,
            wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs,
        )
        val c0Mid = com.mochy.android.ui.components.computeLetterLayerMotion(
            charStarts[0] + (c0DoneMs - charStarts[0]) * 0.5,
            wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs,
        )
        val c0Q3 = com.mochy.android.ui.components.computeLetterLayerMotion(
            charStarts[0] + (c0DoneMs - charStarts[0]) * 0.75,
            wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs,
        )
        val rGlide = 1.0 / 3.0
        val expectedGlideQ1 = (1.5 * (0.5 * 0.25 - (rGlide / (2.0 * Math.PI)) * kotlin.math.sin(Math.PI * 0.25 / rGlide))).toFloat()
        assertEquals(1.65f * expectedGlideQ1, c0Q1.liftDp, 0.001f)
        assertEquals(1f + 0.030f * expectedGlideQ1, c0Q1.scale, 0.0005f)
        assertEquals(1.65f * 0.5f, c0Mid.liftDp, 0.001f)
        assertEquals(1.65f, c0Q1.liftDp + c0Q3.liftDp, 0.001f)

        // Unsung letters y and ? have NOT lifted early when letter 0 finishes tracing (charEnds[0] = 762.5 ms).
        for (unsungIdx in 2 until charCount) {
            val um = com.mochy.android.ui.components.computeLetterLayerMotion(charEnds[0], wStart, wEnd, charStarts[unsungIdx], charEnds[unsungIdx], allUpMs, releaseEndMs)
            assertEquals("unsung letter $unsungIdx lifted early before charStartMs", 0f, um.liftDp, 0.0001f)
            assertEquals("unsung letter $unsungIdx scaled early before charStartMs", 1f, um.scale, 0.0001f)
        }
        // When letter 0 completes its stretched rise (c0DoneMs = +1102.5 ms), it is at exact (1.65dp, 1.030f),
        // r is smoothly rising with overlap, and y / ? are still untouched at (0dp, 1.000f).
        val c0AtDone = com.mochy.android.ui.components.computeLetterLayerMotion(c0DoneMs, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
        assertEquals(1.65f, c0AtDone.liftDp, 0.0005f)
        assertEquals(1.030f, c0AtDone.scale, 0.0005f)
        val rAtC0Done = com.mochy.android.ui.components.computeLetterLayerMotion(c0DoneMs, wStart, wEnd, charStarts[1], charEnds[1], allUpMs, releaseEndMs)
        assertTrue("r should be smoothly climbing during overlap (${rAtC0Done.liftDp})", rAtC0Done.liftDp > 0f && rAtC0Done.liftDp < 1.65f)
        for (unsungIdx in 2 until charCount) {
            val um = com.mochy.android.ui.components.computeLetterLayerMotion(c0DoneMs, wStart, wEnd, charStarts[unsungIdx], charEnds[unsungIdx], allUpMs, releaseEndMs)
            assertEquals("unsung letter $unsungIdx lifted early at c0DoneMs", 0f, um.liftDp, 0.0001f)
            assertEquals("unsung letter $unsungIdx scaled early at c0DoneMs", 1f, um.scale, 0.0001f)
        }

        // c stays locked flat at (1.65dp, 1.030f) across the entire hold until allUpMs.
        var holdPos = c0DoneMs
        while (holdPos <= allUpMs) {
            val cm = com.mochy.android.ui.components.computeLetterLayerMotion(holdPos, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
            assertEquals("c drifted before allUpMs at $holdPos", 1.65f, cm.liftDp, 0.0005f)
            assertEquals("c scale drifted before allUpMs at $holdPos", 1.030f, cm.scale, 0.0005f)
            holdPos += 50.0
        }

        // Narrow-glyph anti-pop floor: a 120ms glyph stretches its rise to charStart + 950ms (never snaps at 700ms).
        val narrowStart = wStart + 500.0
        val narrowEnd = narrowStart + 120.0
        val narrowAt700 = com.mochy.android.ui.components.computeLetterLayerMotion(narrowStart + 700.0, wStart, wEnd, narrowStart, narrowEnd, allUpMs, releaseEndMs)
        assertTrue("narrow glyph finished too fast at 700ms: ${narrowAt700.liftDp}", narrowAt700.liftDp > 0f && narrowAt700.liftDp < 1.65f)
        val narrowAtFloor = com.mochy.android.ui.components.computeLetterLayerMotion(narrowStart + 950.0, wStart, wEnd, narrowStart, narrowEnd, allUpMs, releaseEndMs)
        assertEquals(1.65f, narrowAtFloor.liftDp, 0.0005f)
        assertEquals(1.030f, narrowAtFloor.scale, 0.0005f)

        // Short final glyph overhang cap: 100ms final glyph capped strictly at wordEndMs + 650ms,
        // and worst-case releaseEndMs = wordEndMs + 650 + 1250 = wordEndMs + 1900 < wordEndMs + 2100.
        val shortFinalStart = wEnd - 100.0
        val shortFinalAllUp = minOf(shortFinalStart + 950.0, wEnd + 650.0)
        assertEquals(wEnd + 650.0, shortFinalAllUp, 0.0001)
        val worstCaseRelease = com.mochy.android.ui.components.computeWordHoldReleaseEndMs(wStart, wEnd, shortFinalAllUp)
        assertTrue("worst-case releaseEnd ($worstCaseRelease) must stay < wordEnd + 2100ms", worstCaseRelease < wEnd + 2_100.0)
        assertEquals(1.65f, com.mochy.android.ui.components.computeLetterLayerMotion(shortFinalAllUp, wStart, wEnd, shortFinalStart, wEnd, shortFinalAllUp, worstCaseRelease).liftDp, 0.0005f)

        // At allUpMs, ALL 4 letters are flush at (1.65dp, 1.030f) and word carrier is flush at (1.00dp, 1.007f).
        val wAtAllUp = com.mochy.android.ui.components.computeWordLayerMotion(allUpMs, wStart, wEnd, allUpMs, releaseEndMs)
        assertEquals(1.00f, wAtAllUp.liftDp, 0.0005f)
        assertEquals(1.007f, wAtAllUp.scale, 0.0005f)
        for (i in 0 until charCount) {
            val lm = com.mochy.android.ui.components.computeLetterLayerMotion(allUpMs, wStart, wEnd, charStarts[i], charEnds[i], allUpMs, releaseEndMs)
            assertEquals("letter $i lift at allUpMs", 1.65f, lm.liftDp, 0.0005f)
            assertEquals("letter $i scale at allUpMs", 1.030f, lm.scale, 0.0005f)
        }

        // UNIFIED slow release: all 4 letters descend in EXACT unison from allUpMs to releaseEndMs.
        var prevLetterLift = 1.65f
        var prevWordLift = 1.00f
        for (frac in listOf(0.1, 0.25, 0.4, 0.55, 0.7, 0.85, 1.0)) {
            val pos = allUpMs + (releaseEndMs - allUpMs) * frac
            val wm = com.mochy.android.ui.components.computeWordLayerMotion(pos, wStart, wEnd, allUpMs, releaseEndMs)
            assertTrue("word release not strictly falling at frac=$frac: ${wm.liftDp} >= $prevWordLift", wm.liftDp < prevWordLift)
            val l0 = com.mochy.android.ui.components.computeLetterLayerMotion(pos, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
            assertTrue("letter release not strictly falling at frac=$frac: ${l0.liftDp} >= $prevLetterLift", l0.liftDp < prevLetterLift)
            for (i in 1 until charCount) {
                val li = com.mochy.android.ui.components.computeLetterLayerMotion(pos, wStart, wEnd, charStarts[i], charEnds[i], allUpMs, releaseEndMs)
                assertEquals("letter $i lift diverged from letter 0 during release at frac=$frac", l0.liftDp, li.liftDp, 0.0001f)
                assertEquals("letter $i scale diverged from letter 0 during release at frac=$frac", l0.scale, li.scale, 0.0001f)
            }
            prevLetterLift = l0.liftDp
            prevWordLift = wm.liftDp
        }

        // Combined dual-layer bounds: word <= (1.00dp, 1.007f), letter <= (1.65dp, 1.030f), combined <= (2.65dp, 1.038f).
        var maxCombinedLift = 0f
        var maxCombinedScale = 1f
        for (t in 0..4_600 step 40) {
            val pos = wStart + t.toDouble()
            val wm = com.mochy.android.ui.components.computeWordLayerMotion(pos, wStart, wEnd, allUpMs, releaseEndMs)
            assertTrue("word exceeded 1.00dp at +$t: ${wm.liftDp}", wm.liftDp <= 1.0001f && wm.liftDp >= 0f)
            assertTrue("word exceeded 1.007f at +$t: ${wm.scale}", wm.scale <= 1.0071f && wm.scale >= 1f)
            for (i in 0 until charCount) {
                val lm = com.mochy.android.ui.components.computeLetterLayerMotion(pos, wStart, wEnd, charStarts[i], charEnds[i], allUpMs, releaseEndMs)
                assertTrue("letter $i exceeded 1.65dp at +$t: ${lm.liftDp}", lm.liftDp <= 1.6501f && lm.liftDp >= 0f)
                assertTrue("letter $i exceeded 1.030f at +$t: ${lm.scale}", lm.scale <= 1.0301f && lm.scale >= 1f)
                val combinedLift = wm.liftDp + lm.liftDp
                val combinedScale = wm.scale * lm.scale
                assertTrue("combined lift exceeded 2.65dp at +$t: $combinedLift", combinedLift <= 2.6502f)
                assertTrue("combined scale exceeded 1.038f at +$t: $combinedScale", combinedScale <= 1.038f)
                if (combinedLift > maxCombinedLift) maxCombinedLift = combinedLift
                if (combinedScale > maxCombinedScale) maxCombinedScale = combinedScale
            }
        }
        assertEquals("expected exact dual peak lift", 2.65f, maxCombinedLift, 0.001f)
        assertEquals("expected exact dual peak scale", 1.007f * 1.030f, maxCombinedScale, 0.001f)

        // Settled tail: word == (0.70, 1f), every letter == (0.45, 1f), sum == (1.15, 1f), all < wordEnd + 2100ms.
        val wordSettleEnd = com.mochy.android.ui.components.computeWordLayerSettleEndMs(wStart, wEnd, allUpMs)
        val allSettledMs = maxOf(wordSettleEnd, releaseEndMs)
        assertTrue("allSettledMs ($allSettledMs) strictly inside wordEnd + 2100ms (${wEnd + 2_100.0})", allSettledMs < wEnd + 2_100.0)
        for (pos in listOf(allSettledMs, allSettledMs + 50.0, wEnd + 5_000.0)) {
            val wm = com.mochy.android.ui.components.computeWordLayerMotion(pos, wStart, wEnd, allUpMs, releaseEndMs)
            assertEquals("word lift at $pos", 0.70f, wm.liftDp, 0.0001f)
            assertEquals("word scale at $pos", 1f, wm.scale, 0.0001f)
            for (i in 0 until charCount) {
                val lm = com.mochy.android.ui.components.computeLetterLayerMotion(pos, wStart, wEnd, charStarts[i], charEnds[i], allUpMs, releaseEndMs)
                assertEquals("letter $i lift at $pos", 0.45f, lm.liftDp, 0.0001f)
                assertEquals("letter $i scale at $pos", 1f, lm.scale, 0.0001f)
                assertEquals("combined rest at $pos", 1.15f, wm.liftDp + lm.liftDp, 0.0001f)
                assertEquals("combined scale at $pos", 1f, wm.scale * lm.scale, 0.0001f)
            }
        }

        // Long 7-letter word ("Goodbye", 4800 ms) releases over 1250ms after allUpMs, strictly inside wordEnd + 2100ms.
        val gStart = 5_000.0
        val gDur = 4_800.0
        val gEnd = gStart + gDur
        val gCharDur = gDur / 7.0
        val gLastStart = gStart + 6.0 * gCharDur
        val gLastTraceEnd = minOf(gLastStart + maxOf(gCharDur + (gCharDur * 1.00).coerceAtMost(500.0), 950.0), gEnd + 650.0)
        val gAllUp = maxOf(gEnd, gLastTraceEnd)
        val gReleaseEnd = com.mochy.android.ui.components.computeWordHoldReleaseEndMs(gStart, gEnd, gAllUp)
        assertEquals(gAllUp + 1_250.0, gReleaseEnd, 0.0001)
        assertTrue("Goodbye releaseEnd ($gReleaseEnd) strictly inside gEnd + 2100ms", gReleaseEnd < gEnd + 2_100.0)
        assertEquals(0.45f, com.mochy.android.ui.components.computeLetterLayerMotion(gReleaseEnd, gStart, gEnd, gStart, gStart + gCharDur, gAllUp, gReleaseEnd).liftDp, 0.0001f)

        // Smooth continuity across start, c0Done, wordEndMs, allUpMs, and releaseEndMs on BOTH layers.
        for (boundary in listOf(wStart, wStart + 950.0, wEnd, allUpMs, releaseEndMs)) {
            val before = com.mochy.android.ui.components.computeWordLayerMotion(boundary - 0.5, wStart, wEnd, allUpMs, releaseEndMs)
            val at = com.mochy.android.ui.components.computeWordLayerMotion(boundary, wStart, wEnd, allUpMs, releaseEndMs)
            val after = com.mochy.android.ui.components.computeWordLayerMotion(boundary + 0.5, wStart, wEnd, allUpMs, releaseEndMs)
            assertTrue("word lift jump at $boundary: ${before.liftDp} -> ${at.liftDp} -> ${after.liftDp}",
                kotlin.math.abs(at.liftDp - before.liftDp) < 0.01f && kotlin.math.abs(after.liftDp - at.liftDp) < 0.01f)
            assertTrue("word scale jump at $boundary: ${before.scale} -> ${at.scale} -> ${after.scale}",
                kotlin.math.abs(at.scale - before.scale) < 0.002f && kotlin.math.abs(after.scale - at.scale) < 0.002f)
        }
        for (boundary in listOf(wStart, c0DoneMs, wEnd, allUpMs, releaseEndMs)) {
            val before = com.mochy.android.ui.components.computeLetterMotion(boundary - 0.5, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
            val at = com.mochy.android.ui.components.computeLetterMotion(boundary, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
            val after = com.mochy.android.ui.components.computeLetterMotion(boundary + 0.5, wStart, wEnd, charStarts[0], charEnds[0], allUpMs, releaseEndMs)
            assertTrue("letter lift jump at $boundary: ${before.liftDp} -> ${at.liftDp} -> ${after.liftDp}",
                kotlin.math.abs(at.liftDp - before.liftDp) < 0.01f && kotlin.math.abs(after.liftDp - at.liftDp) < 0.01f)
            assertTrue("letter scale jump at $boundary: ${before.scale} -> ${at.scale} -> ${after.scale}",
                kotlin.math.abs(at.scale - before.scale) < 0.002f && kotlin.math.abs(after.scale - at.scale) < 0.002f)
        }
    }
}
