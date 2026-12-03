package com.prettygoodcomputing.m4.remote

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.prettygoodcomputing.m4.core.remote.PadConfig
import com.prettygoodcomputing.m4.core.remote.RemoteControl

class RemoteActivity : ComponentActivity(), RemoteModel.Window {

    lateinit var model: RemoteModel
        private set

    private val haptics by lazy { Haptics(this) }

    // NsdManager discovery comes with the Android wiring; until then the address is entered by hand
    private val discovery = object : RemoteControl.Discovery {
        private var running = false

        override fun isRunning() = running

        override fun start() {
            running = true
        }

        override fun stop() {
            running = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val settings = RemoteSettings(this)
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
            sensors = BedSensors(this) { model.onGravityChanged(it) },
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
        hideSystemBars()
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

    override fun onIdleChanged(idle: Boolean) {
    }

    // a hidden navigation bar keeps a blanket off Home and Recents, but then it takes two swipes or presses to leave
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightNavigationBars = false
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
