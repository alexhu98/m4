package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.Jav

/**
 * K4's auto bounce and auto fast repeat (PlayerController.recalculateAutoBounce and shouldAutoBounce), rows 118 and 119,
 * asked on every ready before the seek queue runs, as K4's schedulePendingSeek. In a zstream link, once per reset during
 * a seek repeat, the playing file is cut into parts of about 45 min for JAV and prefixed names and 50 for the others,
 * halved unless fast, at most 65 min, and the bounce position is the end of the first part, less a forward seek; with
 * one part it is the file's end. On the way, fast turns off for the others and back on for JAV, unless toggled by hand
 * since the last JAV file. In quiet mode a ready past the bounce position moves on to the next file while a repeat
 * runs, where K4's moves on with the repeat ended too (P5-D71).
 */
class AutoBounce {
    // PlayerController.mAutoBouncePosition: 0 until worked out for this repeat on this file
    var position = 0L
        private set

    // PlayerController.mAutoSeekRepeatFast: fast was turned off for a file of the other type, or kept on over a prefixed
    // name, so a JAV file turns it on again
    var autoFast = false
        private set

    // PlayerController.mAutoSeekRepeatFastCancelled: fast toggled by hand, until a JAV file's recalculation
    var autoFastCancelled = false
        private set

    // PlayerController.resetAutoBounce
    fun reset() {
        position = 0L
    }

    // the state of a new PlayerController
    fun clear() {
        position = 0L
        autoFast = false
        autoFastCancelled = false
    }

    // PlayerController.toggleSeekRepeatFast(isInteractive = true), after the toggle; fast is its new state
    fun fastToggled(fast: Boolean) {
        autoFast = false
        autoFastCancelled = true
        if (fast) reset()
    }

    /**
     * PlayerController.shouldAutoBounce: whether this ready moves on to the next file. toggleFast is
     * toggleSeekRepeatFast(isInteractive = false), neither a touch nor a reset; nextDuration is findNextDuration.
     */
    fun shouldBounce(
        url: String,
        name: String,
        repeat: Boolean,
        fast: Boolean,
        duration: Long,
        currentPosition: Long,
        nextDuration: () -> Long,
        toggleFast: () -> Unit,
        quietMode: () -> Boolean,
    ): Boolean {
        if (!url.contains(AUTO_BOUNCE_FOLDER)) return false
        if (position == 0L) recalculate(name, repeat, fast, duration, currentPosition, nextDuration, toggleFast)
        return quietMode() && repeat && position > 0 && currentPosition > position
    }

    // PlayerController.recalculateAutoBounce
    private fun recalculate(
        name: String,
        repeat: Boolean,
        fastBefore: Boolean,
        duration: Long,
        currentPosition: Long,
        nextDuration: () -> Long,
        toggleFast: () -> Unit,
    ) {
        if (!repeat || duration <= 0) return
        var fast = fastBefore
        val remaining = duration - currentPosition
        var targetPartLength = AUTO_BOUNCE_PART_LENGTH
        when {
            Jav.isJav(name) -> {
                if (!fast && autoFast) {
                    toggleFast()
                    fast = true
                }
                autoFastCancelled = false
                if (nextDuration() in 1..PlaybackRules.REALLY_SHORT_DURATION) {
                    targetPartLength /= 2L
                }
            }
            Jav.hasPrefix(name) -> {
                if (fast && !autoFastCancelled) {
                    autoFast = true
                }
            }
            else -> {
                if (fast && !autoFastCancelled) {
                    toggleFast()
                    fast = false
                    autoFast = true
                }
                targetPartLength = AUTO_BOUNCE_PART_LENGTH_OTHERS
            }
        }
        if (!fast) {
            targetPartLength /= 2L
        }
        var numberOfParts = maxOf(remaining / targetPartLength, 1L)
        var partLength = remaining / numberOfParts
        if (partLength > Bounce.AUTO_BOUNCE_PART_LENGTH_MAX) {
            numberOfParts += 1
            partLength = remaining / numberOfParts
        }
        partLength -= PlaybackRules.seekForwardOffset(duration, fast)
        position = when (numberOfParts) {
            1L -> duration
            else -> currentPosition + partLength
        }
    }

    companion object {
        const val AUTO_BOUNCE_PART_LENGTH = 45 * 60 * 1000L
        const val AUTO_BOUNCE_PART_LENGTH_OTHERS = 50 * 60 * 1000L

        // only zstream, not Bounce's other folders
        private const val AUTO_BOUNCE_FOLDER = "zstream"
    }
}
