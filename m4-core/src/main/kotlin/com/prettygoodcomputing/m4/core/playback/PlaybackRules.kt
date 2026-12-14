package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import kotlin.math.abs
import kotlin.math.sign

// what the player does after a seek forward or a swipe
sealed interface SeekAction {
    data object None : SeekAction

    data class SeekTo(val position: Long, val exact: Boolean = false) : SeekAction

    // the playing file is finished at finishedAt, then the next file plays
    data class PlayNext(val finishedAt: Long) : SeekAction
}

data class StartPoint(val position: Long, val item: FileItem)

/**
 * K4's playback rules (PlayerController). playingDuration is the duration of the file the player is on, which K4
 * uses to tell a short file from a long one even while it picks the start of the next file; 0 means unknown.
 */
object PlaybackRules {
    const val UPDATE_POSITION_INTERVAL = 1000L
    const val BUFFER_HEAP_DIVISOR = 4
    const val SEEK_FORWARD_OFFSET = 30 * 1000
    const val SEEK_FORWARD_OFFSET_SHORT = 9 * 1000
    const val SEEK_BACKWARD_OFFSET = 15 * 1000
    const val SEEK_BACKWARD_OFFSET_SHORT = 8 * 1000
    const val NORMAL_DURATION = 40 * 60 * 1000L
    const val SHORT_DURATION = 15 * 60 * 1000L
    const val REALLY_SHORT_DURATION = 3 * 60 * 1000L
    const val NEAR_BEGINNING = 10 * 1000
    const val NEAR_ENDING = 10 * 1000
    const val NEAR_ENDING_SHORT = 3 * 1000
    const val IS_ENDING = 3 * 1000
    const val PLAYER_ERROR_POSITION_ADJUSTMENT = 5 * 60 * 1000
    const val MAX_SAVE_DATABASE_COUNT = 14
    const val PLAYBACK_SPEED_NORMAL = 1.0f
    const val PLAYBACK_SPEED_MULTIPLIER = 3.0f
    const val PLAYBACK_SPEED_MAX = 6.0f
    const val STOP_FOREGROUND_SERVICE_DELAY_SHORT = 2_000L
    const val STOP_FOREGROUND_SERVICE_DELAY_LONG = 10_000L

    fun isShort(playingDuration: Long): Boolean = playingDuration in 1..SHORT_DURATION

    fun isReallyShort(playingDuration: Long): Boolean = playingDuration in 1..REALLY_SHORT_DURATION

    // at its end a file of 3 min or less is left to the player's own repeat, which flows into a next file that is
    // ready, with no seek; nextReady is asked only for such a file
    fun flowsIntoNext(playingDuration: Long, nextReady: () -> Boolean): Boolean = isReallyShort(playingDuration) && nextReady()

    // Next turns a fast repeat off for a file under 3 min, or one never played, by its saved duration
    fun endsFastRepeat(nextDuration: Long): Boolean = nextDuration < REALLY_SHORT_DURATION

    fun nearEndingOffset(playingDuration: Long): Int = if (isShort(playingDuration)) NEAR_ENDING_SHORT else NEAR_ENDING

    fun nearEnding(position: Long, duration: Long, playingDuration: Long): Boolean =
        position > 0 && duration > 0 && position + nearEndingOffset(playingDuration) > duration

    // 100 for long files, 0 at 10 min or less, scaled between
    private fun variableOffsetPercent(playingDuration: Long): Int = when {
        !isShort(playingDuration) -> 100
        playingDuration in 0..SHORT_DURATION * 2 / 3 -> 0
        else -> (100 * (playingDuration - SHORT_DURATION * 2 / 3) / (SHORT_DURATION / 3)).toInt()
    }

    fun seekForwardOffset(playingDuration: Long, fast: Boolean = false): Int {
        val offset = SEEK_FORWARD_OFFSET_SHORT +
            (SEEK_FORWARD_OFFSET - SEEK_FORWARD_OFFSET_SHORT) * variableOffsetPercent(playingDuration) / 100
        return if (fast) offset * 2 else offset
    }

    fun seekBackwardOffset(playingDuration: Long): Int =
        SEEK_BACKWARD_OFFSET_SHORT + (SEEK_BACKWARD_OFFSET - SEEK_BACKWARD_OFFSET_SHORT) * variableOffsetPercent(playingDuration) / 100

    // where a file starts when it is played again; playing it clears its finished and error marks
    fun startPoint(item: FileItem, playingDuration: Long): StartPoint {
        val start = when {
            item.finished || item.position <= NEAR_BEGINNING || nearEnding(item.position, item.duration, playingDuration) -> 0L
            else -> item.position
        }
        return StartPoint(start, item.copy(position = start, error = false, finished = false))
    }

    // set on every position update while playing, so seeking back clears it again
    fun finishedAt(position: Long, duration: Long): Boolean = duration > 0 && position + nearEndingOffset(duration) * 2 >= duration

    // the last 3 s: the file is marked finished and the next one plays
    fun isEnding(position: Long, duration: Long): Boolean = duration > 0 && position + IS_ENDING > duration

    fun seekForward(position: Long, duration: Long, fast: Boolean = false): SeekAction {
        if (duration <= 0) return SeekAction.None
        if (nearEnding(position, duration, duration)) return SeekAction.PlayNext(position)
        var newPosition = position + seekForwardOffset(duration, fast)
        if (nearEnding(newPosition, duration, duration)) {
            newPosition = duration - nearEndingOffset(duration)
        }
        return SeekAction.SeekTo(maxOf(0L, newPosition))
    }

    fun seekBackward(position: Long, playingDuration: Long): SeekAction =
        SeekAction.SeekTo(maxOf(0L, position - seekBackwardOffset(playingDuration)), exact = true)

    // a horizontal swipe: near the ending a swipe right plays next, otherwise it seeks by how far and how fast it went
    fun jump(position: Long, duration: Long, swipeDistance: Float, swipeVelocity: Float, playingDuration: Long): SeekAction = when {
        duration <= 0 -> SeekAction.None
        swipeDistance > 0 && nearEnding(position, duration, playingDuration) -> SeekAction.PlayNext(position)
        else -> SeekAction.SeekTo(seekPosition(position, duration, swipeDistance, swipeVelocity))
    }

    // 5 s every 60 px, faster swipes go further; in Float, as K4 computes it
    fun seekPosition(startPosition: Long, duration: Long, swipeDistance: Float, swipeVelocity: Float): Long {
        var position = startPosition
        val direction = sign(swipeDistance)
        val distance = abs(swipeDistance)
        val secondsInPixels = 5.0f
        val pixelsDistance = 120.0f / 2f
        var velocityFactor = 1.0f
        if (swipeVelocity > 2000.0f || swipeVelocity < -2000.0f) {
            velocityFactor = swipeVelocity / 500.0f
        } else if (swipeVelocity > 500.0f || swipeVelocity < -500.0f) {
            velocityFactor = swipeVelocity / 1000.0f
        }
        val seconds = secondsInPixels * (distance / pixelsDistance) * abs(velocityFactor)
        position += (direction * seconds * 1000f).toInt()
        if (position >= duration) {
            position = duration - NEAR_ENDING
        }
        if (position < 0) {
            position = 0
        }
        return position
    }

    // PlayerService's stop after an exit: 2 s, or 10 s if the service never reached the foreground
    fun serviceStopDelay(foregroundStarted: Boolean): Long =
        if (foregroundStarted) STOP_FOREGROUND_SERVICE_DELAY_SHORT else STOP_FOREGROUND_SERVICE_DELAY_LONG

    // a playback error moves the position 5 min on, or marks the file finished near its end, and marks it errored
    fun afterError(item: FileItem, playingDuration: Long): FileItem {
        val newPosition = item.position + PLAYER_ERROR_POSITION_ADJUSTMENT
        return when (nearEnding(newPosition, item.duration, playingDuration)) {
            true -> item.copy(finished = true, error = true)
            false -> item.copy(position = newPosition, error = true)
        }
    }

    // PlayerController.stepFastForward: 1x, 3x, 6x, then back to 1x
    fun stepSpeed(speed: Float): Float = when (speed < PLAYBACK_SPEED_MAX) {
        true -> minOf(PLAYBACK_SPEED_MAX, speed * PLAYBACK_SPEED_MULTIPLIER)
        false -> PLAYBACK_SPEED_NORMAL
    }

    // PlayerFragment.fileListEquals: as many files, each prepared one among them, in any order
    fun sameFiles(prepared: List<String>, files: List<String>): Boolean =
        prepared.size == files.size && files.toHashSet().containsAll(prepared)

    // the player buffers at most a quarter of the heap, so a high bitrate file can't run a small phone out of memory
    fun targetBufferBytes(maxMemory: Long): Int = (maxMemory / BUFFER_HEAP_DIVISOR).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** K4's save cadence while playing: saves on the first position update, then waits one update longer each time, up to 15. */
class SaveCadence {
    private var updatePositionCount = 0
    private var saveDatabaseCount = 0

    fun reset() {
        updatePositionCount = 0
        saveDatabaseCount = 0
    }

    // true when this position update should save
    fun onPositionUpdate(): Boolean {
        if (updatePositionCount < saveDatabaseCount) {
            updatePositionCount++
            return false
        }
        updatePositionCount = 0
        saveDatabaseCount = minOf(PlaybackRules.MAX_SAVE_DATABASE_COUNT, saveDatabaseCount + 1)
        return true
    }
}
