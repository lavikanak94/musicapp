package com.mochy.android.playback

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
}
