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

object QueueLogic {
    const val RESTART_THRESHOLD_MS = 3_000L

    fun onPreviousPressed(positionMs: Long, hasPreviousItem: Boolean): PreviousAction {
        return if (positionMs >= RESTART_THRESHOLD_MS || !hasPreviousItem) {
            PreviousAction.RESTART_CURRENT
        } else {
            PreviousAction.SKIP_PREVIOUS
        }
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
