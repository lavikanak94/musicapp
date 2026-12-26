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
    /** Strictly favors true Apple/TTML word sync > enhanced LRC > line-synced LRC > plain. */
    val qualityScore: Int
        get() = when {
            isWordSynced && isOfficialTtml -> 1000
            isWordSynced -> 800
            isSynced -> 400
            lines.isNotEmpty() -> 100
            else -> 0
        }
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
