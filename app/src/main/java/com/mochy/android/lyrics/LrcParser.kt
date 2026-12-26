package com.mochy.android.lyrics

data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class LyricLine(
    val startMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val isWordSynced: Boolean,
    val source: String,
)

object LrcParser {
    private val lineTimeRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimeRegex = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]+)""")
    private val metaTagRegex = Regex("""^\[(?:ar|ti|al|by|offset|re|ve|length):.*]$""", RegexOption.IGNORE_CASE)

    fun parse(raw: String, source: String = "LRCLIB"): ParsedLyrics {
        val text = raw.trim()
        if (text.isEmpty()) {
            return ParsedLyrics(emptyList(), isSynced = false, isWordSynced = false, source = source)
        }

        val syncedLines = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()
        var anyWordTiming = false

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || metaTagRegex.matches(line)) continue

            val matches = lineTimeRegex.findAll(line).toList()
            if (matches.isEmpty()) {
                plainLines += line
                continue
            }

            val body = line.substring(matches.last().range.last + 1).trim()
            val wordMatches = wordTimeRegex.findAll(body).toList()
            val cleanText = if (wordMatches.isNotEmpty()) {
                wordMatches.joinToString("") { it.groupValues[4] }.trim()
            } else {
                body
            }

            for (m in matches) {
                val startMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                val words = if (wordMatches.isNotEmpty()) {
                    anyWordTiming = true
                    wordMatches.mapIndexed { idx, wm ->
                        val ws = toMillis(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3])
                        val we = if (idx + 1 < wordMatches.size) {
                            toMillis(
                                wordMatches[idx + 1].groupValues[1],
                                wordMatches[idx + 1].groupValues[2],
                                wordMatches[idx + 1].groupValues[3],
                            )
                        } else {
                            ws + 600L
                        }
                        LyricWord(wm.groupValues[4], ws, we.coerceAtLeast(ws + 1L))
                    }
                } else {
                    emptyList()
                }
                syncedLines += LyricLine(startMs = startMs, text = cleanText, words = words)
            }
        }

        if (syncedLines.isNotEmpty()) {
            val sorted = syncedLines.sortedBy { it.startMs }
            return ParsedLyrics(
                lines = sorted,
                isSynced = true,
                isWordSynced = anyWordTiming,
                source = source,
            )
        }

        return ParsedLyrics(
            lines = plainLines.map { LyricLine(startMs = 0L, text = it) },
            isSynced = false,
            isWordSynced = false,
            source = source,
        )
    }

    fun activeLineIndex(lyrics: ParsedLyrics?, positionMs: Long): Int {
        if (lyrics == null || !lyrics.isSynced || lyrics.lines.isEmpty()) return -1
        var active = -1
        for (i in lyrics.lines.indices) {
            if (lyrics.lines[i].startMs <= positionMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }

    private fun toMillis(minStr: String, secStr: String, fracStr: String): Long {
        val mins = minStr.toLongOrNull() ?: 0L
        val secs = secStr.toLongOrNull() ?: 0L
        val fracMs = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (mins * 60_000L) + (secs * 1_000L) + fracMs
    }
}
