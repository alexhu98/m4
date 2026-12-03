package com.prettygoodcomputing.m4.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * Wire protocol shared by the K4 remote control server (main phone) and the K4 Remote app.
 *
 *   GET  /api/status         -> RemoteStatus JSON
 *   GET  /api/status?wait=N  -> RemoteStatus JSON once its version is no longer N, or after STATUS_WAIT_MAX
 *   POST /api/cmd/<command>  -> RemoteStatus JSON after the command is applied
 *
 * Every request carries the pairing code shown in K4 Settings, in the X-K4-Code header
 * (or the "code" query parameter, handy for curl).
 *
 * Commands are explicit rather than toggles, so a retried or doubled request cannot flip state.
 * The exceptions press something on the main phone, one press each: the volume keys, tap / back_tap / tap_release
 * which are the down and the lift of K4's Forward and Back buttons, corner_tap which is a press of the player's
 * top corner (in quiet mode it steps the playing speed 1x, 3x, 6x and back, otherwise it is a tap), hold_pause which goes
 * back to 10 s before where the remote's last tap started and pauses, stop which leaves the player for the file list,
 * or exits K4 when already there, and pinch which steps the zoom or turns the video once, like the gesture on K4.
 *
 * jump takes the swipe's horizontal distance (dp) and speed (dp/s), negative to the left, as the
 * "distance" and "velocity" query parameters; K4 turns them into a seek like a swipe on its own screen.
 *
 * pinch takes how much two fingers spread (percent of where they landed, under 100 when they closed) and turned
 * (degrees, -180 to 180) as the "scale" and "angle" query parameters; K4 zooms or rotates the video like a pinch
 * or a twist on its own screen.
 *
 * next and previous take "finished=1" for a swipe that drifted left, which marks the video playing as finished first,
 * like that diagonal swipe on K4's player; an older K4 ignores it and just plays next or previous.
 * They also take the swipe's vertical distance (dp) and speed (dp/s) as "distance" and "velocity", which in K4's
 * file list move the selection one row, or more for a long or fast swipe; an older K4 ignores them and moves one row.
 *
 * select_opposite in K4's file list selects the row as far from the other end as the selected one is from its end,
 * so the first and the last swap, the second and the one before last, and so on, moving on to the closest
 * unfinished row if that one is finished; an older K4 answers 404.
 *
 * disconnect says the remote has gone (exited, in the background, or its screen off), so K4 stops counting it
 * as connected now rather than 30 s after its last request; an older K4 answers 404 and waits those 30 s.
 *
 * The status version only changes with something a poll would show, not with the position moving on as it plays,
 * so a remote waiting on it works the position out from position, playing and speed. A version of 0 is a K4
 * that does not hold a status request, and answers right away.
 */
object RemoteProtocol {
    const val SERVICE_TYPE = "_k4remote._tcp"
    const val DEFAULT_PORT = 8765

    const val HEADER_CODE = "X-K4-Code"
    const val PARAM_CODE = "code"
    const val PARAM_DISTANCE = "distance"
    const val PARAM_VELOCITY = "velocity"
    const val PARAM_SCALE = "scale"
    const val PARAM_ANGLE = "angle"
    const val PARAM_WAIT = "wait"
    const val PARAM_FINISHED = "finished"

    const val STATUS_WAIT_MAX = 8000L

    const val PATH_STATUS = "/api/status"
    const val PATH_COMMAND = "/api/cmd/"

    const val COMMAND_SEEK_FORWARD = "seek_forward"
    const val COMMAND_SEEK_BACKWARD = "seek_backward"
    const val COMMAND_REPEAT_START = "repeat_start"
    const val COMMAND_REPEAT_STOP = "repeat_stop"
    const val COMMAND_REPEAT_FAST_ON = "repeat_fast_on"
    const val COMMAND_REPEAT_FAST_OFF = "repeat_fast_off"
    const val COMMAND_PLAY = "play"
    const val COMMAND_PAUSE = "pause"
    const val COMMAND_NEXT = "next"
    const val COMMAND_PREVIOUS = "previous"
    const val COMMAND_TAP = "tap"
    const val COMMAND_BACK_TAP = "back_tap"
    const val COMMAND_TAP_RELEASE = "tap_release"
    const val COMMAND_CORNER_TAP = "corner_tap"
    const val COMMAND_HOLD_PAUSE = "hold_pause"
    const val COMMAND_JUMP = "jump"
    const val COMMAND_PINCH = "pinch"
    const val COMMAND_STOP = "stop"
    const val COMMAND_BLANK = "blank"
    const val COMMAND_VOLUME_UP = "volume_up"
    const val COMMAND_VOLUME_DOWN = "volume_down"
    const val COMMAND_DISCONNECT = "disconnect"
    const val COMMAND_WAKE = "wake"
    const val COMMAND_IDLE = "idle"
    const val COMMAND_SELECT_OPPOSITE = "select_opposite"

    val COMMANDS = setOf(
        COMMAND_SEEK_FORWARD,
        COMMAND_SEEK_BACKWARD,
        COMMAND_REPEAT_START,
        COMMAND_REPEAT_STOP,
        COMMAND_REPEAT_FAST_ON,
        COMMAND_REPEAT_FAST_OFF,
        COMMAND_PLAY,
        COMMAND_PAUSE,
        COMMAND_NEXT,
        COMMAND_PREVIOUS,
        COMMAND_TAP,
        COMMAND_BACK_TAP,
        COMMAND_TAP_RELEASE,
        COMMAND_CORNER_TAP,
        COMMAND_HOLD_PAUSE,
        COMMAND_JUMP,
        COMMAND_PINCH,
        COMMAND_STOP,
        COMMAND_BLANK,
        COMMAND_VOLUME_UP,
        COMMAND_VOLUME_DOWN,
        COMMAND_DISCONNECT,
        COMMAND_WAKE,
        COMMAND_IDLE,
        COMMAND_SELECT_OPPOSITE
    )
}

sealed class RemoteCommand {
    abstract val name: String
    open val params: Map<String, String> get() = emptyMap()

    data class Plain(override val name: String) : RemoteCommand() {
        init {
            require(name in RemoteProtocol.COMMANDS && name !in TYPED_COMMANDS) {
                "Not a plain command: $name"
            }
        }
    }

    data class Next(
        val markFinished: Boolean = false,
        val distance: Float = 0f,
        val velocity: Float = 0f
    ) : RemoteCommand() {
        override val name get() = RemoteProtocol.COMMAND_NEXT
        override val params get() = swipeParams(markFinished, distance, velocity)
    }

    data class Previous(
        val markFinished: Boolean = false,
        val distance: Float = 0f,
        val velocity: Float = 0f
    ) : RemoteCommand() {
        override val name get() = RemoteProtocol.COMMAND_PREVIOUS
        override val params get() = swipeParams(markFinished, distance, velocity)
    }

    // whole dp, so that the query does not depend on the locale's decimal separator
    data class Jump(val distance: Float, val velocity: Float) : RemoteCommand() {
        override val name get() = RemoteProtocol.COMMAND_JUMP
        override val params get() = linkedMapOf(
            RemoteProtocol.PARAM_DISTANCE to distance.roundToInt().toString(),
            RemoteProtocol.PARAM_VELOCITY to velocity.roundToInt().toString()
        )
    }

    // whole percent and degrees, for the same reason
    data class Pinch(val scale: Float, val angle: Float) : RemoteCommand() {
        override val name get() = RemoteProtocol.COMMAND_PINCH
        override val params get() = linkedMapOf(
            RemoteProtocol.PARAM_SCALE to (scale * 100).roundToInt().toString(),
            RemoteProtocol.PARAM_ANGLE to angle.roundToInt().toString()
        )
    }

    companion object {
        private val TYPED_COMMANDS = setOf(
            RemoteProtocol.COMMAND_NEXT,
            RemoteProtocol.COMMAND_PREVIOUS,
            RemoteProtocol.COMMAND_JUMP,
            RemoteProtocol.COMMAND_PINCH
        )

        fun parse(name: String, params: Map<String, String>): RemoteCommand? = when (name) {
            RemoteProtocol.COMMAND_NEXT -> Next(
                params[RemoteProtocol.PARAM_FINISHED] == FINISHED,
                params.floatOrDefault(RemoteProtocol.PARAM_DISTANCE, 0f),
                params.floatOrDefault(RemoteProtocol.PARAM_VELOCITY, 0f)
            )
            RemoteProtocol.COMMAND_PREVIOUS -> Previous(
                params[RemoteProtocol.PARAM_FINISHED] == FINISHED,
                params.floatOrDefault(RemoteProtocol.PARAM_DISTANCE, 0f),
                params.floatOrDefault(RemoteProtocol.PARAM_VELOCITY, 0f)
            )
            RemoteProtocol.COMMAND_JUMP -> Jump(
                params.floatOrDefault(RemoteProtocol.PARAM_DISTANCE, 0f),
                params.floatOrDefault(RemoteProtocol.PARAM_VELOCITY, 0f)
            )
            // a pinch's spread comes in percent
            RemoteProtocol.COMMAND_PINCH -> Pinch(
                params.floatOrDefault(RemoteProtocol.PARAM_SCALE, 100f) / 100f,
                params.floatOrDefault(RemoteProtocol.PARAM_ANGLE, 0f)
            )
            in RemoteProtocol.COMMANDS -> Plain(name)
            else -> null
        }

        private const val FINISHED = "1"

        private fun swipeParams(markFinished: Boolean, distance: Float, velocity: Float) =
            linkedMapOf<String, String>().apply {
                if (markFinished) put(RemoteProtocol.PARAM_FINISHED, FINISHED)
                putPositiveWhole(RemoteProtocol.PARAM_DISTANCE, distance)
                putPositiveWhole(RemoteProtocol.PARAM_VELOCITY, velocity)
            }

        private fun MutableMap<String, String>.putPositiveWhole(key: String, value: Float) {
            val whole = value.roundToInt()
            if (whole > 0) put(key, whole.toString())
        }

        private fun Map<String, String>.floatOrDefault(key: String, default: Float) =
            this[key]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default
    }
}

@Serializable
data class RemoteStatus(
    val active: Boolean = false,
    val title: String = "",
    val position: Long = 0L,
    val duration: Long = 0L,
    val playing: Boolean = false,
    val repeat: Boolean = false,
    val repeatFast: Boolean = false,
    val speed: Float = 1f,
    val version: Long = 0L
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromJson(text: String): RemoteStatus = json.decodeFromString(serializer(), text)
    }
}
