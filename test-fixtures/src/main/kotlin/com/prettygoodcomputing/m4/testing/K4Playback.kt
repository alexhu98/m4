package com.prettygoodcomputing.m4.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * K4's playback rules, recorded by K4's PlaybackRecordingTest on an emulator; k4-playback.json is a byte-identical copy.
 * A case whose intendedDifference is set records a K4 bug M4 fixes (rows 98, 112, 114), not what M4 should do.
 */
object K4Playback {
    @Serializable
    data class Environment(val sdk: Int, val locale: String)

    @Serializable
    data class StartCase(
        val position: Long,
        val duration: Long,
        val finished: Boolean,
        val error: Boolean,
        val playingDuration: Long,
        val start: Long,
        val positionAfter: Long,
        val finishedAfter: Boolean,
        val errorAfter: Boolean,
    )

    @Serializable
    data class NearEndingCase(val position: Long, val duration: Long, val playingDuration: Long, val nearEnding: Boolean)

    @Serializable
    data class OffsetCase(val duration: Long, val nearEndingOffset: Int, val seekForward: Int, val seekForwardFast: Int, val seekBackward: Int)

    @Serializable
    data class SeekCase(val start: Long, val duration: Long, val distance: Float, val velocity: Float, val position: Long)

    @Serializable
    data class PlayFile(val deleted: Boolean, val finished: Boolean, val error: Boolean)

    @Serializable
    data class Outcome(val index: Int?, val hangs: Boolean, val error: String?, val intendedDifference: String?)

    @Serializable
    data class FindCase(
        val name: String,
        val files: List<PlayFile>,
        val current: Int,
        val disabled: Boolean,
        val backgroundController: Boolean,
        val released: Boolean,
        val next: Outcome,
        val previous: Outcome,
    )

    @Serializable
    data class MediaItemCase(
        val url: String,
        val streamingUrl: String,
        val uri: String,
        val mediaId: String,
        val source: String,
        val intendedDifference: String?,
    )

    @Serializable
    data class Recording(
        val about: String,
        val environment: Environment,
        val startPositions: List<StartCase>,
        val nearEnding: List<NearEndingCase>,
        val offsets: List<OffsetCase>,
        val seekPositions: List<SeekCase>,
        val nextAndPrevious: List<FindCase>,
        val mediaItems: List<MediaItemCase>,
    )

    fun load(): Recording {
        val text = K4Playback::class.java.getResource("/k4-playback.json")?.readText()
            ?: error("k4-playback.json is missing from test-fixtures' resources")
        return Json.decodeFromString(text)
    }
}
