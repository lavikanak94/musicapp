package com.mochy.android.lyrics

data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isBackground: Boolean = false,
)

/**
 * Consecutive syllables with no whitespace between them belong to one non-breaking word group
 * so long words never split mid-syllable across wrapped lines.
 */
data class WordGroup(
    val syllables: List<LyricWord>,
)

data class LyricLine(
    val startMs: Long,
    val endMs: Long = 0L,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val isDuetRight: Boolean = false,
    val isBackground: Boolean = false,
    val backgroundText: String = "",
    val backgroundWords: List<LyricWord> = emptyList(),
) {
    val wordGroups: List<WordGroup> by lazy { groupLexicalWords(words) }
    val backgroundWordGroups: List<WordGroup> by lazy { groupLexicalWords(backgroundWords) }
}

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val isWordSynced: Boolean,
    val isOfficialTtml: Boolean = false,
    val source: String = "Unknown",
    val songWriters: List<String> = emptyList(),
) {
    /** Base quality tier matching desktop LyricsParser (1000 word TTML > 800 word LRC > 400 synced > 100 plain). */
    val qualityScore: Int
        get() = when {
            isWordSynced && isOfficialTtml -> 1000
            isWordSynced -> 800
            isSynced -> 400
            lines.isNotEmpty() -> 100
            else -> 0
        }
}

data class InterludeGap(
    val afterLineIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val nextIsSecondary: Boolean = false,
)

data class InterludeState(
    val active: Boolean = false,
    val isIntro: Boolean = false,
    val afterLineIndex: Int = -2,
    val nextIsSecondary: Boolean = false,
    val progress: Float = 0f,
    val gapMs: Long = 0L,
)

const val INTERLUDE_MIN_GAP_MS = 3_800L

/**
 * Exact port of desktop /home/lavi/Musicapp/src/lyrics/LyricsModel.cpp interludeStateAt().
 */
fun ParsedLyrics.computeInterludes(): List<InterludeGap> {
    if (!isSynced || lines.size < 2) return emptyList()
    val gaps = mutableListOf<InterludeGap>()
    var runningMaxEnd = 0L
    for (i in 0 until lines.lastIndex) {
        val l = lines[i]
        var endI = l.endMs
        if (l.words.isNotEmpty()) endI = maxOf(endI, l.words.last().endMs)
        if (l.backgroundWords.isNotEmpty()) endI = maxOf(endI, l.backgroundWords.last().endMs)
        runningMaxEnd = maxOf(runningMaxEnd, endI)
        val next = lines[i + 1]
        if (next.startMs - runningMaxEnd >= INTERLUDE_MIN_GAP_MS && runningMaxEnd > l.startMs) {
            gaps += InterludeGap(
                afterLineIndex = i,
                startMs = runningMaxEnd,
                endMs = next.startMs,
                nextIsSecondary = next.isDuetRight,
            )
        }
    }
    return gaps
}

fun ParsedLyrics.interludeStateAt(effectiveMs: Long, cachedGaps: List<InterludeGap> = computeInterludes()): InterludeState {
    if (!isSynced || lines.isEmpty()) return InterludeState()
    val firstMs = lines.first().startMs
    val introSec = lines.first().isDuetRight
    if (firstMs >= 2_000L && effectiveMs >= 0L && effectiveMs < firstMs - 340L) {
        return InterludeState(
            active = true,
            isIntro = true,
            afterLineIndex = -1,
            nextIsSecondary = introSec,
            progress = (effectiveMs.toFloat() / firstMs.toFloat()).coerceIn(0f, 1f),
            gapMs = firstMs,
        )
    }
    for (g in cachedGaps) {
        if (effectiveMs >= g.startMs - 80L && effectiveMs < g.endMs - 360L) {
            val span = (g.endMs - g.startMs).coerceAtLeast(1L).toFloat()
            return InterludeState(
                active = true,
                isIntro = false,
                afterLineIndex = g.afterLineIndex,
                nextIsSecondary = g.nextIsSecondary,
                progress = ((effectiveMs - g.startMs).toFloat() / span).coerceIn(0f, 1f),
                gapMs = g.endMs - g.startMs,
            )
        }
    }
    return InterludeState()
}

fun groupLexicalWords(words: List<LyricWord>): List<WordGroup> {
    if (words.isEmpty()) return emptyList()
    val groups = mutableListOf<WordGroup>()
    val current = mutableListOf<LyricWord>()
    for (w in words) {
        current += w
        if (w.text.endsWith(' ') || w.text.endsWith('\t') || w.text.endsWith('-')) {
            groups += WordGroup(current.toList())
            current.clear()
        }
    }
    if (current.isNotEmpty()) groups += WordGroup(current.toList())
    return groups
}
