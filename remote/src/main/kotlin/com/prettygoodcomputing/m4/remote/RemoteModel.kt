package com.prettygoodcomputing.m4.remote

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.GesturePad
import com.prettygoodcomputing.m4.core.remote.PadConfig
import com.prettygoodcomputing.m4.core.remote.RemoteClient
import com.prettygoodcomputing.m4.core.remote.RemoteControl
import com.prettygoodcomputing.m4.core.remote.Timers
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What K4 Remote's RemoteActivity showed and did on its screen, apart from the window itself. */
class RemoteModel(
    private val context: Context,
    private val settings: RemoteSettings,
    client: RemoteClient,
    padConfig: PadConfig,
    discovery: RemoteControl.Discovery,
    sensors: RemoteControl.Sensors,
    wifiLocks: RemoteControl.WifiLocks,
    private val window: Window,
    private val timers: Timers,
    clock: () -> Long,
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val battery: () -> Int = { context.batteryPercent() },
) : RemoteControl.Host {

    /** What only the activity can do. */
    interface Window {
        fun tick()
        fun exit()
        fun onIdleChanged(idle: Boolean)
    }

    val pad = GesturePad(padConfig, timers)
    val control = RemoteControl(client, pad, discovery, sensors, wifiLocks, this, timers, clock)

    var connection by mutableStateOf("")
        private set
    var title by mutableStateOf("")
        private set
    var duration by mutableStateOf("")
        private set
    var playState by mutableStateOf("")
        private set
    var clockText by mutableStateOf("")
        private set
    var hintShown by mutableStateOf(true)
        private set
    var covered by mutableStateOf(false)
        private set
    var pauseWhenIdleChecked by mutableStateOf(settings.pauseWhenIdle)
        private set
    var connectionDialogShown by mutableStateOf(false)
        private set

    val hint: String = listOf(R.string.gesture_hint, R.string.gesture_hint_flip, R.string.gesture_hint_rest)
        .joinToString("\n") { context.getString(it) }

    private val clockFormat = SimpleDateFormat("h:mm", Locale.ROOT)
    private var clockTimer: Cancelable? = null
    private var hideHintTimer: Cancelable? = null

    init {
        update()
    }

    /** The screen came to the front. */
    fun start() {
        showHint()
        control.start()
        updateClock()
    }

    /** The screen left. */
    fun leave() {
        control.leave()
        cancelClock()
        cancelHideHint()
    }

    fun onGravityChanged(z: Float) = control.onGravityChanged(z)

    /** Discovery found the player at address. */
    fun onServerFound(address: String) {
        settings.address = address
        control.onServerFound()
    }

    // volume keys press K4's volume keys, even with nothing playing since the last poll may be behind,
    // ignoring auto-repeat so that holding a key does not flood the player
    fun onKeyDown(keyCode: Int, repeatCount: Int): Boolean {
        val command = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> RemoteProtocol.COMMAND_VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> RemoteProtocol.COMMAND_VOLUME_DOWN
            else -> return false
        }
        if (repeatCount == 0) {
            control.sendCommand(command)
        }
        return true
    }

    fun togglePauseWhenIdle() {
        val on = !settings.pauseWhenIdle
        settings.pauseWhenIdle = on
        pauseWhenIdleChecked = on
    }

    fun findAgain() {
        settings.address = ""
        control.findAgain()
        update()
    }

    fun showConnectionDialog() {
        connectionDialogShown = true
    }

    fun dismissConnectionDialog() {
        connectionDialogShown = false
    }

    val savedAddress get() = settings.address
    val savedPairingCode get() = settings.pairingCode

    fun saveConnection(pairingCode: String, address: String) {
        connectionDialogShown = false
        settings.pairingCode = pairingCode.trim()
        settings.address = RemoteSettings.normalizeAddress(address.trim())
        control.onConnectionSaved()
        update()
    }

    override fun hasAddress() = settings.address.isNotEmpty()

    override fun pauseWhenIdle() = settings.pauseWhenIdle

    override fun onStatusResult() = update()

    override fun onCommand() = scheduleHideHint()

    override fun onIdleChanged(idle: Boolean) = window.onIdleChanged(idle)

    override fun onCoveredChanged(covered: Boolean) {
        this.covered = covered
    }

    override fun tick() = window.tick()

    override fun exit() = window.exit()

    private fun update() {
        val poller = control.poller
        val address = settings.address
        connection = when {
            poller.unauthorized -> context.getString(R.string.wrong_pairing_code)
            poller.connected -> context.getString(R.string.connected_to, address)
            address.isEmpty() -> context.getString(R.string.searching)
            else -> context.getString(R.string.not_connected, address)
        }
        val status = poller.status
        val active = control.isControllable()
        title = if (active) status.title else ""
        duration = if (active) formatTime(status.duration) else ""
        val playing = context.getString(if (status.playing) R.string.state_playing else R.string.state_paused)
        playState = when {
            !active -> ""
            status.repeatFast -> context.getString(R.string.state_repeat_fast, playing)
            status.repeat -> context.getString(R.string.state_repeat, playing)
            else -> playing
        }
    }

    // this phone's battery and the time, as K4's player shows them, turning over on the minute with the main phone's
    private fun updateClock() {
        cancelClock()
        val now = wallClock()
        clockText = context.getString(R.string.clock_text, battery(), clockFormat.format(Date(now)))
        clockTimer = timers.post(CLOCK_INTERVAL - now % CLOCK_INTERVAL) { updateClock() }
    }

    private fun cancelClock() {
        clockTimer?.cancel()
        clockTimer = null
    }

    private fun showHint() {
        cancelHideHint()
        hintShown = true
    }

    private fun scheduleHideHint() {
        if (hintShown) {
            cancelHideHint()
            hideHintTimer = timers.post(HINT_SHOW_TIME) {
                hideHintTimer = null
                hintShown = false
            }
        }
    }

    private fun cancelHideHint() {
        hideHintTimer?.cancel()
        hideHintTimer = null
    }

    companion object {
        const val HINT_SHOW_TIME = 5000L
        const val HINT_FADE_DURATION = 500
        const val CLOCK_INTERVAL = 60 * 1000L

        fun formatTime(time: Long): String {
            val seconds = time / 1000L % 60
            val minutes = time / 60000L % 60
            val hours = time / 3600000L
            return when (hours > 0) {
                true -> String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
                false -> String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
            }
        }
    }
}
