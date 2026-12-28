package com.mochy.android.lyrics

import kotlin.math.abs

const val LYRIC_LINE_LEAD_IN_MS = 300L
const val INTERLUDE_MIN_GAP_MS = 4_500L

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
    val agent: String = "",
    val isDuetRight: Boolean = false,
    val isBackground: Boolean = false,
    val backgroundText: String = "",
    val backgroundWords: List<LyricWord> = emptyList(),
) {
    val wordGroups: List<WordGroup> by lazy { groupLexicalWords(words) }
    val displayText: String by lazy { preventTrailingOrphanText(text) }
    val displayBackgroundText: String by lazy { preventTrailingOrphanText(backgroundText) }
    val displayWordClusters: List<List<WordGroup>> by lazy { pairTrailingOrphanGroups(wordGroups) }
    val backgroundWordGroups: List<WordGroup> by lazy { groupLexicalWords(backgroundWords) }
    val displayBackgroundClusters: List<List<WordGroup>> by lazy { pairTrailingOrphanGroups(backgroundWordGroups) }
}

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val isWordSynced: Boolean,
    val isOfficialTtml: Boolean = false,
    val source: String = "Unknown",
    val formatTag: String = "",
    val songWriters: List<String> = emptyList(),
    val curator: String = "",
    val unisonSongId: String = "",
    val unisonCuratorId: String = "",
) {
    /** Base quality tier (1000 word TTML > 800 word LRC > 400 synced > 100 plain). */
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

data class LineFrameState(
    val active: Boolean = false,
    val awakening: Float = 0f,
    val dist: Int = 0,
    val blurDp: Float = 0f,
    val opacity: Float = 1f,
)

data class LyricsFrameSnapshot(
    val anchorIndex: Int = -1,
    val states: List<LineFrameState> = emptyList(),
)

/** Returns the effective end timestamp of a lyric line, including word and background spans. */
fun ParsedLyrics.lineEffectiveEndMs(index: Int): Long {
    val l = lines.getOrNull(index) ?: return 0L
    var endMs = maxOf(l.startMs, l.endMs)
    if (l.words.isNotEmpty()) endMs = maxOf(endMs, l.words.last().endMs)
    if (l.backgroundWords.isNotEmpty()) endMs = maxOf(endMs, l.backgroundWords.last().endMs)
    return endMs
}

/** Returns true when line [index] genuinely overlaps the next line's start timestamp. */
fun ParsedLyrics.lineHasGenuineOverlapWithNext(index: Int): Boolean {
    if (index !in 0 until lines.lastIndex) return false
    val cur = lines[index]
    val nxt = lines[index + 1]
    val endMs = lineEffectiveEndMs(index)
    val diffAgent = cur.agent.isNotEmpty() && nxt.agent.isNotEmpty() &&
        !cur.agent.equals(nxt.agent, ignoreCase = true)
    return if (diffAgent) endMs > nxt.startMs + 80L else endMs > nxt.startMs + 260L
}

/** Finds instrumental interlude gaps of at least [INTERLUDE_MIN_GAP_MS] ms. */
fun ParsedLyrics.computeInterludes(): List<InterludeGap> {
    if (!isSynced || lines.size < 2) return emptyList()
    val gaps = mutableListOf<InterludeGap>()
    var runningMaxEnd = 0L
    for (i in 0 until lines.lastIndex) {
        val l = lines[i]
        val endI = lineEffectiveEndMs(i)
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

fun ParsedLyrics.hasInterludeAfter(index: Int, cachedGaps: List<InterludeGap> = computeInterludes()): Boolean =
    cachedGaps.any { it.afterLineIndex == index }

fun ParsedLyrics.gapAfterLineForPosition(effMs: Double, cachedGaps: List<InterludeGap>): Int {
    for (g in cachedGaps) {
        if (effMs >= (g.startMs - 80).toDouble() && effMs < (g.endMs - 620).toDouble()) {
            return g.afterLineIndex
        }
    }
    return -2
}

fun ParsedLyrics.interludeStateAt(effectiveMs: Long, cachedGaps: List<InterludeGap> = computeInterludes()): InterludeState {
    if (!isSynced || lines.isEmpty()) return InterludeState()
    val firstMs = lines.first().startMs
    val introSec = lines.first().isDuetRight
    // Scale progress evenly over [0 .. firstMs - 560ms] so 3rd dot fills cleanly right before fade-out before line 0.
    val introExitMs = (firstMs - 560L).coerceAtLeast(1L)
    if (firstMs >= 2_000L && effectiveMs >= 0L && effectiveMs < introExitMs) {
        return InterludeState(
            active = true,
            isIntro = true,
            afterLineIndex = -1,
            nextIsSecondary = introSec,
            progress = (effectiveMs.toFloat() / introExitMs.toFloat()).coerceIn(0f, 1f),
            gapMs = firstMs,
        )
    }
    for (g in cachedGaps) {
        val gapEndExitMs = (g.endMs - 620L).coerceAtLeast(g.startMs + 1L)
        if (effectiveMs >= g.startMs - 80L && effectiveMs < gapEndExitMs) {
            val span = (gapEndExitMs - g.startMs).coerceAtLeast(1L).toFloat()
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

/**
 * Returns whether line [index] is active at [effectiveMs], supporting overlapping duets
 * and holding gaps under [INTERLUDE_MIN_GAP_MS] ms until the next line starts.
 */
fun ParsedLyrics.isLineActiveAt(
    index: Int,
    effectiveMs: Double,
    cachedGaps: List<InterludeGap> = computeInterludes(),
): Boolean {
    if (!isSynced || index !in lines.indices) return false
    val line = lines[index]
    val enterMs = (line.startMs - LYRIC_LINE_LEAD_IN_MS).toDouble()
    if (effectiveMs < enterMs) return false

    val endMs = lineEffectiveEndMs(index)
    val exitMs = endMs.toDouble() + 120.0
    if (effectiveMs <= exitMs) {
        if (index + 1 < lines.size) {
            val nextIgniteMs = lines[index + 1].startMs.toDouble()
            if (effectiveMs >= nextIgniteMs && !lineHasGenuineOverlapWithNext(index)) {
                return false
            }
        }
        return true
    }

    if (!hasInterludeAfter(index, cachedGaps) && index + 1 < lines.size) {
        val nextIgniteMs = lines[index + 1].startMs.toDouble()
        if (effectiveMs < nextIgniteMs) return true
    }
    return false
}

fun ParsedLyrics.lineAwakeningAt(
    index: Int,
    effectiveMs: Double,
    cachedGaps: List<InterludeGap> = computeInterludes(),
): Float {
    if (!isSynced || index !in lines.indices) return 0f
    if (isLineActiveAt(index, effectiveMs, cachedGaps)) return 1f
    val enterMs = (lines[index].startMs - LYRIC_LINE_LEAD_IN_MS).toDouble()
    val awakenWindowMs = 200.0
    if (effectiveMs >= enterMs - awakenWindowMs && effectiveMs < enterMs) {
        val u = ((effectiveMs - (enterMs - awakenWindowMs)) / awakenWindowMs).coerceIn(0.0, 1.0).toFloat()
        return u * u * (3f - 2f * u)
    }
    return 0f
}

fun ParsedLyrics.lineExitTailAt(
    index: Int,
    effectiveMs: Double,
    cachedGaps: List<InterludeGap> = computeInterludes(),
): Float {
    if (!isSynced || index !in lines.indices) return 0f
    if (isLineActiveAt(index, effectiveMs, cachedGaps)) return 0f
    // Cross-fade outgoing line over 280 ms starting right when the next line ignites (next.startMs)
    // or at its own exitMs when followed by an interlude/overlap so it does not fade out before ignition.
    val ownExitMs = lineEffectiveEndMs(index).toDouble() + 120.0
    val handoffStartMs = if (index + 1 < lines.size && !lineHasGenuineOverlapWithNext(index)) {
        if (hasInterludeAfter(index, cachedGaps)) ownExitMs
        else lines[index + 1].startMs.toDouble()
    } else {
        ownExitMs
    }
    val fadeTailMs = 280.0
    if (effectiveMs >= handoffStartMs && effectiveMs < handoffStartMs + fadeTailMs) {
        val u = ((effectiveMs - handoffStartMs) / fadeTailMs).coerceIn(0.0, 1.0).toFloat()
        return 1f - (u * u * (3f - 2f * u))
    }
    return 0f
}

/**
 * Returns true for lines held solid #FFFFFF alongside the next active line during genuine
 * overlapping TTML/duet blocks so both phrases stay bright and crisp until the second finishes.
 */
fun ParsedLyrics.computeOverlapHoldFlags(
    activeFlags: BooleanArray,
    effectiveMs: Double,
    cachedGaps: List<InterludeGap>,
): BooleanArray {
    val n = lines.size
    val held = BooleanArray(n)
    for (i in 0 until n - 1) {
        if (hasInterludeAfter(i, cachedGaps)) continue
        if (!lineHasGenuineOverlapWithNext(i)) continue
        val nextActive = activeFlags[i + 1]
        val nextEnd = lineEffectiveEndMs(i + 1).toDouble() + 120.0
        if (nextActive && effectiveMs >= lines[i].startMs.toDouble() - LYRIC_LINE_LEAD_IN_MS && effectiveMs <= nextEnd) {
            held[i] = true
        }
    }
    return held
}

fun desktopLineBlurRadius(distance: Int, glassQuality: String): Float {
    val d = abs(distance)
    if (d == 0) return 0f
    val q = glassQuality.trim().lowercase()
    if (q == "reduced") return 0f
    val r = when (d) {
        1 -> 1.6f
        2 -> 3.5f
        3 -> 4.9f
        else -> 5.6f
    }
    return if (q == "balanced") minOf(r * 0.72f, 3.8f) else r
}

fun desktopLineTargetOpacity(distance: Int, isPast: Boolean, isBackground: Boolean, isSynced: Boolean): Float {
    if (!isSynced) return if (isBackground) 0.65f else 0.90f
    val d = abs(distance)
    if (d == 0) return if (isBackground) 0.84f else 1.0f
    val base = when (d) {
        1 -> if (isPast) 0.26f else 0.32f
        2 -> if (isPast) 0.18f else 0.24f
        else -> if (isPast) 0.11f else 0.15f
    }
    return if (isBackground) base * 0.78f else base
}

fun desktopManualScrollBlurRadius(distanceFromFocus: Int, glassQuality: String): Float {
    val d = abs(distanceFromFocus)
    val q = glassQuality.trim().lowercase()
    if (q == "reduced" || d == 0) return 0f
    val r = when (d) {
        1 -> 0.8f
        2 -> 2.0f
        else -> 3.4f
    }
    return if (q == "balanced") minOf(r * 0.65f, 2.2f) else r
}

fun desktopManualScrollTargetOpacity(distanceFromFocus: Int, isBackground: Boolean): Float {
    val d = abs(distanceFromFocus)
    val base = when (d) {
        0 -> 0.92f
        1 -> 0.62f
        2 -> 0.38f
        else -> 0.22f
    }
    return if (isBackground) base * 0.78f else base
}

/**
 * Computes desktop-exact active set, distance, awakening, blur, opacity, and monotonic scroll anchor
 * in a single O(N) pass per frame.
 */
fun ParsedLyrics.computeFrameSnapshot(
    effectiveMs: Double,
    glassQuality: String,
    cachedGaps: List<InterludeGap>,
    prevAnchor: Int,
    soughtBackward: Boolean,
): LyricsFrameSnapshot {
    val n = lines.size
    if (n == 0) return LyricsFrameSnapshot(-1, emptyList())
    if (!isSynced) {
        return LyricsFrameSnapshot(
            anchorIndex = -1,
            states = lines.map { l ->
                LineFrameState(dist = 0, opacity = if (l.isBackground) 0.65f else 0.90f)
            },
        )
    }

    val activeFlags = BooleanArray(n)
    val activeIndices = ArrayList<Int>(4)
    for (i in 0 until n) {
        val act = isLineActiveAt(i, effectiveMs, cachedGaps)
        activeFlags[i] = act
        if (act) activeIndices.add(i)
    }
    val heldFlags = computeOverlapHoldFlags(activeFlags, effectiveMs, cachedGaps)
    for (i in 0 until n) {
        if (heldFlags[i] && !activeFlags[i]) {
            activeFlags[i] = true
            activeIndices.add(i)
        }
    }

    val firstMs = lines.first().startMs
    val gapAfter = gapAfterLineForPosition(effectiveMs, cachedGaps)
    val rawAnchor = when {
        firstMs >= 2_000L && effectiveMs < (firstMs - LYRIC_LINE_LEAD_IN_MS).toDouble() -> -1
        gapAfter >= 0 -> if (!soughtBackward && prevAnchor > gapAfter) prevAnchor else gapAfter
        activeIndices.isNotEmpty() -> {
            // Keep the first active line anchored at the top slot during dual-active overlaps
            // so both blocks remain visible beneath the header until both complete.
            val earliest = activeIndices.minOrNull() ?: activeIndices.first()
            if (!soughtBackward && prevAnchor > earliest) prevAnchor else earliest
        }
        else -> {
            var fb = -1
            val lead = effectiveMs + LYRIC_LINE_LEAD_IN_MS.toDouble()
            for (i in 0 until n) {
                if (lines[i].startMs.toDouble() <= lead) fb = i else break
            }
            if (!soughtBackward && fb >= 0 && prevAnchor > fb) prevAnchor else fb
        }
    }

    val states = ArrayList<LineFrameState>(n)
    for (i in 0 until n) {
        val act = activeFlags[i]
        val dist = when {
            act -> 0
            activeIndices.isNotEmpty() -> {
                var best = Int.MAX_VALUE
                for (a in activeIndices) best = minOf(best, abs(i - a))
                best
            }
            gapAfter >= 0 -> if (i <= gapAfter) (gapAfter - i + 1) else (i - gapAfter)
            effectiveMs < (firstMs - LYRIC_LINE_LEAD_IN_MS).toDouble() -> i + 1
            rawAnchor >= 0 -> maxOf(1, abs(i - rawAnchor))
            else -> i + 1
        }
        val awakening = if (act) 1f else lineAwakeningAt(i, effectiveMs, cachedGaps)
        val exitTail = if (act) 0f else lineExitTailAt(i, effectiveMs, cachedGaps)
        val wake = maxOf(awakening, exitTail)
        val blur = if (wake >= 0.999f) 0f else desktopLineBlurRadius(dist, glassQuality) * (1f - wake)
        val baseOp = desktopLineTargetOpacity(dist, isPast = i < rawAnchor, isBackground = lines[i].isBackground, isSynced = true)
        val activeOp = if (lines[i].isBackground) 0.84f else 1.0f
        // Pre-sweep incoming word-synced lines awaken to unsungAlpha (0.44f), NEVER flashing 100% solid white
        // before word 0 ignites. Already-lit outgoing lines (exitTail > 0) fade smoothly from activeOp.
        val isUnsungWordLine = isWordSynced && lines[i].words.isNotEmpty() &&
            effectiveMs < lines[i].words.first().startMs.toDouble()
        val targetOp = if (!act && exitTail <= 0f && isUnsungWordLine) {
            minOf(activeOp, 0.44f)
        } else {
            activeOp
        }
        val op = if (act) activeOp else baseOp + (targetOp - baseOp) * wake
        states.add(LineFrameState(active = act, awakening = awakening, dist = dist, blurDp = blur, opacity = op))
    }

    return LyricsFrameSnapshot(anchorIndex = rawAnchor, states = states)
}

/**
 * Holds the scroll anchor on the previous line until the incoming word-synced line's
 * first word timestamp so scroll glide, active-line scale, and word sweep all start together.
 */
fun resolveScrollAnchorIndex(
    lyrics: ParsedLyrics?,
    snapshotAnchorIndex: Int,
    effectiveMs: Double,
): Int {
    if (lyrics == null || !lyrics.isWordSynced || snapshotAnchorIndex < 0) return snapshotAnchorIndex
    val line = lyrics.lines.getOrNull(snapshotAnchorIndex) ?: return snapshotAnchorIndex
    val firstWordMs = line.words.firstOrNull()?.startMs ?: return snapshotAnchorIndex
    return if (effectiveMs < firstWordMs.toDouble()) snapshotAnchorIndex - 1 else snapshotAnchorIndex
}

/**
 * Gates word-by-word sweep rendering strictly on active selection and word start time.
 * Pre-mounted queued rows (anchorDist > 0 before their start time) never sweep or brighten early.
 */
fun shouldActivateWordSweep(
    isLineActive: Boolean,
    anchorDist: Int,
    isWordSynced: Boolean,
    firstWordStartMs: Long?,
    effectiveMs: Double,
    isManualScroll: Boolean,
): Boolean {
    if (!isLineActive || isManualScroll) return false
    if (isWordSynced && firstWordStartMs != null && effectiveMs < firstWordStartMs.toDouble()) {
        return false
    }
    return anchorDist == 0 || (anchorDist > 0 && isWordSynced && firstWordStartMs != null && effectiveMs >= firstWordStartMs.toDouble())
}

/** Computes clamped [0f, 1f] syllable sweep progress, forced to 0f when sweep is gated off. */
fun computeSyllableSweep(
    sweepAllowed: Boolean,
    effectiveMs: Double,
    startMs: Long,
    endMs: Long,
): Float {
    if (!sweepAllowed) return 0f
    val durMs = (endMs - startMs).coerceAtLeast(1L).toDouble()
    return ((effectiveMs - startMs.toDouble()) / durMs).coerceIn(0.0, 1.0).toFloat()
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

private fun cleanWordLen(txt: String): Int =
    txt.trim().trimEnd(',', '.', '!', '?', ';', ':').length

/**
 * Prevents lonely 1-3 char orphan words (e.g. "I love it when you turn me / on" or "So now I gotta turn it / on")
 * from stranding alone on the final line while keeping every syllable's own [startMs, endMs] timing independent.
 */
fun pairTrailingOrphanGroups(groups: List<WordGroup>): List<List<WordGroup>> {
    if (groups.size < 4) return groups.map { listOf(it) }
    val prev = groups[groups.size - 2]
    val last = groups.last()
    val prevLen = cleanWordLen(prev.syllables.joinToString("") { it.text })
    val lastLen = cleanWordLen(last.syllables.joinToString("") { it.text })
    if (lastLen in 1..3 && prevLen in 1..5) {
        val out = ArrayList<List<WordGroup>>(groups.size - 1)
        for (i in 0 until groups.size - 2) out += listOf(groups[i])
        out += listOf(prev, last)
        return out
    }
    return groups.map { listOf(it) }
}

/** Matches pairTrailingOrphanGroups() on non-active / manual-scroll Text lines via non-breaking space. */
fun preventTrailingOrphanText(raw: String): String {
    val s = raw.trimEnd()
    val lastSpace = s.lastIndexOf(' ')
    if (lastSpace <= 0 || lastSpace >= s.lastIndex) return raw
    val before = s.substring(0, lastSpace)
    val prevSpace = before.lastIndexOf(' ')
    if (prevSpace < 0) return raw
    val tail = s.substring(lastSpace + 1)
    val prev = before.substring(prevSpace + 1)
    // Require at least 4 words so short 2-3 word phrases aren't forced strangely.
    if (before.substring(0, prevSpace).indexOf(' ') < 0) return raw
    return if (cleanWordLen(tail) in 1..3 && cleanWordLen(prev) in 1..5) {
        before + "\u00A0" + tail
    } else {
        raw
    }
}
