package com.prettygoodcomputing.m4.remote

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.prettygoodcomputing.m4.core.remote.PadConfig

class RemoteActivity : ComponentActivity(), RemoteModel.Window {

    lateinit var model: RemoteModel
        private set

    private val haptics by lazy { Haptics(this) }

    lateinit var discovery: NsdDiscovery
        private set
    lateinit var sensors: BedSensors
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val settings = RemoteSettings(this)
        discovery = NsdDiscovery(NsdDiscovery.SystemNsd(this)) { model.onServerFound(it) }
        sensors = BedSensors(this) { model.onGravityChanged(it) }
        val metrics = resources.displayMetrics
        val padConfig = PadConfig(
            density = metrics.density,
            xdpi = metrics.xdpi,
            touchSlop = ViewConfiguration.get(this).scaledTouchSlop,
            honorsCanceledFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
        )
        model = RemoteModel(
            context = this,
            settings = settings,
            client = HttpRemoteClient({ settings.address }, { settings.pairingCode }),
            padConfig = padConfig,
            discovery = discovery,
            sensors = sensors,
            wifiLocks = WifiLocks(this),
            window = this,
            timers = HandlerTimers(),
            clock = SystemClock::elapsedRealtime,
        )
        // Back is ignored, a stray edge swipe on the blanket must not close the remote; Exit in the menu does
        onBackPressedDispatcher.addCallback(this) {}
        setContent {
            RemoteTheme {
                RemoteScreen(model)
            }
        }
        setUpWindow()
        if (settings.pairingCode.isEmpty()) {
            model.showConnectionDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        model.start()
    }

    override fun onPause() {
        super.onPause()
        model.leave()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        model.onKeyDown(keyCode, event.repeatCount) || super.onKeyDown(keyCode, event)

    override fun tick() = haptics.tick()

    override fun exit() = finish()

    override fun onIdleChanged(idle: Boolean) = updateKeepScreenOn(idle)

    private fun setUpWindow() {
        window.attributes = window.attributes.apply {
            screenBrightness = SCREEN_BRIGHTNESS
        }
        updateKeepScreenOn(model.control.idle)
        setShowWhenLocked(true)
        hideSystemBars()
    }

    private fun updateKeepScreenOn(idle: Boolean) {
        when (idle) {
            true -> window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            false -> window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // a hidden navigation bar keeps a blanket off Home and Recents, but then it takes two swipes or presses to leave
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightNavigationBars = false
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        const val SCREEN_BRIGHTNESS = 0.01f
    }
}
