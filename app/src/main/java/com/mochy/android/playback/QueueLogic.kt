package com.mochy.android.playback

import com.mochy.android.data.Track

enum class PreviousAction {
    RESTART_CURRENT,
    SKIP_PREVIOUS,
}

enum class RepeatModeState {
    OFF,
    ALL,
    ONE;

    fun next(): RepeatModeState = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

/**
 * Pure playback history state used for Previous/Next navigation across local, online, and Automix tracks.
 * [playedHistory] is ordered oldest -> newest (most recently left track is `last()`).
 * [upcomingQueue] is ordered next -> later (immediately next track is `first()`).
 */
data class PlaybackHistoryState(
    val currentTrack: Track? = null,
    val playedHistory: List<Track> = emptyList(),
    val upcomingQueue: List<Track> = emptyList(),
)

sealed class StepPreviousResult {
    data object RestartCurrent : StepPreviousResult()
    data class PlayTrack(
        val target: Track,
        val state: PlaybackHistoryState,
    ) : StepPreviousResult()
}

sealed class StepNextResult {
    data object None : StepNextResult()
    data class PlayTrack(
        val target: Track,
        val state: PlaybackHistoryState,
        val usedAutomixFallback: Boolean,
    ) : StepNextResult()
}

object QueueLogic {
    const val RESTART_THRESHOLD_MS = 3_000L
    const val MAX_PLAYED_HISTORY = 100

    fun stableTrackKey(track: Track?): String = when {
        track == null -> ""
        track.ytVideoId.isNotEmpty() -> "yt:${track.ytVideoId}"
        track.uriString.isNotEmpty() -> "uri:${track.uriString}"
        else -> "id:${track.id}"
    }

    /**
     * Appends [outgoing] to [history] (guarding against consecutive duplicate entries) and enforces [maxSize].
     */
    fun pushHistory(
        history: List<Track>,
        outgoing: Track?,
        maxSize: Int = MAX_PLAYED_HISTORY,
    ): List<Track> {
        if (outgoing == null || maxSize <= 0) return history.takeLast(maxSize.coerceAtLeast(0))
        val outKey = stableTrackKey(outgoing)
        val base = if (history.isNotEmpty() && stableTrackKey(history.last()) == outKey) {
            history
        } else {
            history + outgoing
        }
        return if (base.size > maxSize) base.takeLast(maxSize) else base
    }

    fun onPreviousPressed(positionMs: Long, hasPreviousItem: Boolean): PreviousAction {
        return if (positionMs > RESTART_THRESHOLD_MS || !hasPreviousItem) {
            PreviousAction.RESTART_CURRENT
        } else {
            PreviousAction.SKIP_PREVIOUS
        }
    }

    /**
     * Steps backward one track using the standard > 3000 ms restart rule:
     * - [positionMs] > 3000 ms -> [StepPreviousResult.RestartCurrent] (history & upcoming untouched)
     * - non-empty [PlaybackHistoryState.playedHistory] -> pop most recent track, push current track
     *   to the FRONT of [PlaybackHistoryState.upcomingQueue] (no consecutive duplicate), play popped track at 0 ms.
     * - empty history -> [StepPreviousResult.RestartCurrent] safely.
     */
    fun stepPrevious(
        state: PlaybackHistoryState,
        positionMs: Long,
        maxHistory: Int = MAX_PLAYED_HISTORY,
    ): StepPreviousResult {
        val action = onPreviousPressed(positionMs, hasPreviousItem = state.playedHistory.isNotEmpty())
        if (action == PreviousAction.RESTART_CURRENT || state.playedHistory.isEmpty()) {
            return StepPreviousResult.RestartCurrent
        }
        val prevTrack = state.playedHistory.last()
        val remainingHistory = state.playedHistory.dropLast(1).takeLast(maxHistory)
        val cur = state.currentTrack
        val nextUpcoming = if (cur == null) {
            state.upcomingQueue
        } else {
            val curKey = stableTrackKey(cur)
            val prevKey = stableTrackKey(prevTrack)
            when {
                curKey == prevKey -> state.upcomingQueue
                state.upcomingQueue.isNotEmpty() && stableTrackKey(state.upcomingQueue.first()) == curKey -> state.upcomingQueue
                else -> listOf(cur) + state.upcomingQueue
            }
        }
        return StepPreviousResult.PlayTrack(
            target = prevTrack,
            state = PlaybackHistoryState(
                currentTrack = prevTrack,
                playedHistory = remainingHistory,
                upcomingQueue = nextUpcoming,
            ),
        )
    }

    /**
     * Steps forward one track:
     * - Always consumes [PlaybackHistoryState.upcomingQueue] first (preserving stepped-back tracks in exact order
     *   without touching [automixFallback]).
     * - Falls back to [automixFallback] only when upcoming is empty.
     * - Pushes outgoing [PlaybackHistoryState.currentTrack] onto [PlaybackHistoryState.playedHistory].
     */
    fun stepNext(
        state: PlaybackHistoryState,
        automixFallback: Track? = null,
        maxHistory: Int = MAX_PLAYED_HISTORY,
    ): StepNextResult {
        val hasUpcoming = state.upcomingQueue.isNotEmpty()
        val nextTrack = if (hasUpcoming) state.upcomingQueue.first() else automixFallback ?: return StepNextResult.None
        val remainingUpcoming = if (hasUpcoming) state.upcomingQueue.drop(1) else emptyList()
        val nextHistory = pushHistory(state.playedHistory, state.currentTrack, maxHistory)
        return StepNextResult.PlayTrack(
            target = nextTrack,
            state = PlaybackHistoryState(
                currentTrack = nextTrack,
                playedHistory = nextHistory,
                upcomingQueue = remainingUpcoming,
            ),
            usedAutomixFallback = !hasUpcoming,
        )
    }

    /**
     * Manual start of a different track/queue: pushes [previousCurrent] onto [currentPlayedHistory]
     * when it differs from [newTrack], so Previous steps cleanly back to what was playing before.
     */
    fun onStartManualTrack(
        currentPlayedHistory: List<Track>,
        previousCurrent: Track?,
        newTrack: Track,
        maxHistory: Int = MAX_PLAYED_HISTORY,
    ): List<Track> {
        if (previousCurrent == null) return currentPlayedHistory.takeLast(maxHistory)
        if (stableTrackKey(previousCurrent) == stableTrackKey(newTrack)) {
            return currentPlayedHistory.takeLast(maxHistory)
        }
        return pushHistory(currentPlayedHistory, previousCurrent, maxHistory)
    }

    /**
     * Inserts [track] immediately after [currentTrack] (index 0 of [upcomingQueue], ahead of existing
     * queued items and Automix). Guards against duplicating [currentTrack] or the track already at
     * index 0; if [track] already sits later in [upcomingQueue], moves it to the front without duplicating.
     */
    fun enqueuePlayNext(
        currentTrack: Track?,
        upcomingQueue: List<Track>,
        track: Track,
    ): List<Track> {
        val newKey = stableTrackKey(track)
        if (newKey.isEmpty()) return upcomingQueue
        if (currentTrack != null && stableTrackKey(currentTrack) == newKey) return upcomingQueue
        if (upcomingQueue.isNotEmpty() && stableTrackKey(upcomingQueue.first()) == newKey) return upcomingQueue
        val rest = upcomingQueue.filterNot { stableTrackKey(it) == newKey }
        return listOf(track) + rest
    }

    /**
     * Appends [track] to the end of the user Up Next / stepped-back block, strictly BEFORE Automix (FIFO).
     * Guards consecutive duplicate entries by [stableTrackKey] without disturbing existing queued tracks.
     */
    fun enqueueUpNextFifo(
        currentTrack: Track?,
        upcomingQueue: List<Track>,
        track: Track,
    ): List<Track> {
        val newKey = stableTrackKey(track)
        val tail = upcomingQueue.lastOrNull() ?: currentTrack
        if (tail != null && newKey.isNotEmpty() && stableTrackKey(tail) == newKey) {
            return upcomingQueue
        }
        return upcomingQueue + track
    }

    /**
     * Jumps to [historyIndex] inside [PlaybackHistoryState.playedHistory] (oldest -> newest):
     * - Tracks strictly before [historyIndex] remain in [PlaybackHistoryState.playedHistory].
     * - Intermediate tracks after [historyIndex] + [PlaybackHistoryState.currentTrack] are shifted
     *   to the FRONT of [PlaybackHistoryState.upcomingQueue] in chronological order.
     * - Existing user Up Next / stepped-back tracks stay intact behind them (Automix untouched).
     */
    fun jumpToHistoryIndex(
        state: PlaybackHistoryState,
        historyIndex: Int,
        maxHistory: Int = MAX_PLAYED_HISTORY,
    ): StepPreviousResult.PlayTrack? {
        if (historyIndex !in state.playedHistory.indices) return null
        val target = state.playedHistory[historyIndex]
        val remainingHistory = state.playedHistory.take(historyIndex).takeLast(maxHistory)
        val shifted = buildList {
            addAll(state.playedHistory.drop(historyIndex + 1))
            state.currentTrack?.let(::add)
        }
        val combinedUpcoming = mutableListOf<Track>()
        for (item in shifted + state.upcomingQueue) {
            val key = stableTrackKey(item)
            val prevKey = combinedUpcoming.lastOrNull()?.let(::stableTrackKey)
            if (combinedUpcoming.isEmpty() && key.isNotEmpty() && key == stableTrackKey(target)) {
                continue
            }
            if (prevKey != null && key.isNotEmpty() && prevKey == key) {
                continue
            }
            combinedUpcoming.add(item)
        }
        return StepPreviousResult.PlayTrack(
            target = target,
            state = PlaybackHistoryState(
                currentTrack = target,
                playedHistory = remainingHistory,
                upcomingQueue = combinedUpcoming,
            ),
        )
    }

    /**
     * Maps `(current, upcoming)` into the flat `(queue, queueIndex)` shape expected by `QueuePanel`
     * (`upNextItems = queue.drop(queueIndex + 1)`) without duplicating [current].
     */
    fun toUiQueueAndIndex(current: Track?, upcoming: List<Track>): Pair<List<Track>, Int> {
        if (current == null) return upcoming to (if (upcoming.isEmpty()) -1 else 0)
        return (listOf(current) + upcoming) to 0
    }

    /**
     * Reorders [queue] moving [fromIndex] -> [toIndex] while preserving which track is [currentIndex].
     * Mirrors desktop `QueueController::moveItem` semantics cleanly and safely.
     */
    fun moveItem(
        queue: List<Track>,
        currentIndex: Int,
        fromIndex: Int,
        toIndex: Int,
    ): Pair<List<Track>, Int> {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
            return queue to currentIndex
        }
        val updated = queue.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        val newCurrent = when {
            currentIndex < 0 -> currentIndex
            currentIndex == fromIndex -> toIndex
            fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
            fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        return updated to newCurrent
    }
}
