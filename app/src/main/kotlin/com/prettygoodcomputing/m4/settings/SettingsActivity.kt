package com.prettygoodcomputing.m4.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.M4Theme
import com.prettygoodcomputing.m4.core.remote.M4RemoteService
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.streaming.StreamingSetting

/** K4's SettingsActivity: Up and Back return to the list, which then reconnects to the server and redraws. */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val setting = StreamingSetting(this)
        setContent {
            M4Theme {
                SettingsScreen(
                    M4Application.preferences,
                    setting::value,
                    setting::setValue,
                    M4Application.streamingServer::getActive,
                    remoteAddress = { M4RemoteService.address() },
                    pairingCode = { RemoteServer.pairingCode(M4Application.preferences) },
                    onUp = ::finish,
                )
            }
        }
    }

    companion object {
        fun newIntent(context: Context): Intent = Intent(context, SettingsActivity::class.java)
    }
}
