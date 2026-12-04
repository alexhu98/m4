package com.prettygoodcomputing.m4

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.prettygoodcomputing.m4.core.StartupPermissions
import com.prettygoodcomputing.m4.player.PlaybackConnection
import com.prettygoodcomputing.m4.player.PlayerScreen
import com.prettygoodcomputing.m4.player.PlayerScreenState

class MainActivity : ComponentActivity() {
    internal val playback by lazy {
        PlaybackConnection(this, M4Application.fileItems, M4Application.log).also { it.onClose = ::onPlaybackClosed }
    }

    // the player screen's state while it shows (K4's mPlayerFragmentActive), null with the list
    private var player by mutableStateOf<PlayerScreenState?>(null)

    internal val playerShown: Boolean
        get() = player != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            M4Theme {
                when (val state = player) {
                    null -> M4App()
                    else -> PlayerScreen(playback, onFinish = ::closePlayer, state = state)
                }
            }
        }
        if (savedInstanceState == null) requestStartupPermissions()
    }

    // MainActivity.playItem and PlayerFragment.playItem: with the player showing, url plays in the open playlist;
    // otherwise the player shows with its overlay and opens the playlist at url
    fun play(url: String, files: List<String>) {
        if (player != null) {
            playback.playItem(url)
            return
        }
        player = PlayerScreenState().apply { showOverlay() }
        playback.open(url, files)
    }

    // PlayerFragment.onStop: leaving the player stops it and closes M4
    override fun onStop() {
        super.onStop()
        if (player != null) {
            playback.stop()
            closePlayer(exitApp = true)
        }
    }

    override fun onDestroy() {
        playback.release()
        super.onDestroy()
    }

    // the session closed the player: the playlist ended or couldn't open (to the list), or it stopped on its own, from
    // the notification or a headset (out of M4, as K4's onStop callback runs exitPlayer(true))
    private fun onPlaybackClosed(exitApp: Boolean) {
        if (player == null) return
        playback.stop()
        closePlayer(exitApp)
    }

    // MainActivity.onPlayerFragmentFinish, once the player was stopped: the list with the records saved, or exitApp
    private fun closePlayer(exitApp: Boolean) {
        if (player == null) return
        player = null
        if (exitApp) exitApp() else M4Application.fileItems.save()
    }

    // MainActivity.exitApp(true); an activity already finishing (a notification tap clears the task) leaves the task
    private fun exitApp() {
        M4Application.fileItems.save(removeDeleted = true)
        if (!isFinishing) finishAndRemoveTask()
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        M4Application.log.v(TAG, "startup permissions $results")
    }

    private fun requestStartupPermissions() {
        val missing = StartupPermissions.toRequest(Build.VERSION.SDK_INT) {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionRequest.launch(missing.toTypedArray())
    }

    private companion object {
        const val TAG = "M4MainActivity"
    }
}

@Composable
fun M4App() {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        }
    }
}
