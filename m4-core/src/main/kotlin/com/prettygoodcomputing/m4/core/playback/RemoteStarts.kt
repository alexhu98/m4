package com.prettygoodcomputing.m4.core.playback

/**
 * PlayerController's jump and rest starts. A swipe on the remote starts with a tap that has already sought forward by the
 * time the jump arrives, so the tap marks where it started and a jump within 1.5 s on the same file goes from there.
 * A finger left resting on the remote holds first, and the hold's repeat seeks on while its owner falls asleep, so every
 * remote tap marks where it started, and the rest within 10 s goes back there, the finished mark as it was. Each mark is
 * used up when read, in time or not. Times are on the elapsedRealtime clock, as K4's.
 */
class RemoteStarts(private val elapsedRealtime: () -> Long) {
    data class RestStart(val url: String, val position: Long, val finished: Boolean)

    private var jumpStartUrl = ""
    private var jumpStartPosition = 0L
    private var jumpStartTime = 0L

    private var restStart = RestStart("", 0L, false)
    private var restStartTime = 0L

    fun markJumpStart(url: String, position: Long) {
        jumpStartUrl = url
        jumpStartPosition = position
        jumpStartTime = elapsedRealtime()
    }

    // where a jump on url goes from: the marked position, unless the tap has already moved on to the next file
    fun jumpFrom(url: String, position: Long): Long {
        val marked = jumpStartTime > 0 && jumpStartUrl == url && elapsedRealtime() - jumpStartTime < JUMP_START_TIMEOUT
        jumpStartTime = 0L
        return if (marked) jumpStartPosition else position
    }

    fun markRestStart(url: String, position: Long, finished: Boolean) {
        restStart = RestStart(url, position, finished)
        restStartTime = elapsedRealtime()
    }

    // the marked rest start, before ms earlier and not below 0, which the repeat may have left for a later file,
    // or null when no tap has just been marked
    fun takeRestStart(before: Long = 0L): RestStart? {
        val marked = restStartTime > 0 && restStart.url.isNotEmpty() && elapsedRealtime() - restStartTime < REST_START_TIMEOUT
        restStartTime = 0L
        return if (marked) restStart.copy(position = maxOf(0L, restStart.position - before)) else null
    }

    companion object {
        // PlayerController's constants
        const val JUMP_START_TIMEOUT = 1500L
        const val REST_START_TIMEOUT = 10 * 1000L
        const val HOLD_REWIND = 10 * 1000L
    }
}
