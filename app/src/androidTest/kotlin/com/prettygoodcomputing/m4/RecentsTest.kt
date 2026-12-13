package com.prettygoodcomputing.m4

import android.app.ActivityManager
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Recents on a device: playing from any folder but the first keeps M4's task out of Recents until the player closes to
 * the list; playing from the first leaves it there. The folders are two names with nothing in them, put back
 * afterwards; the clip is a minute of silence, as in PlayerLifecycleTest.
 */
@RunWith(AndroidJUnit4::class)
class RecentsTest {
    private val device = DeviceSupport()
    private val settings = M4Application.folderSettings
    private val savedFolders = settings.selectedFolders()
    private val savedLastFolder = settings.lastSelectedFolder()
    private val savedLastItems = settings.lastSelectedItems()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun putBack() {
        try {
            device.stopServiceAndDeleteClips()
        } finally {
            settings.setSelectedFolders(savedFolders)
            settings.setLastSelectedFolder(savedLastFolder)
            settings.setLastSelectedItems(savedLastItems)
        }
    }

    private fun playFromFolder(index: Int, test: (MainActivity) -> Unit) {
        val clip = device.clip("silence-1min.mp4", "recents.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain {
                activity.list.setSelectedFolders(FOLDERS)
                activity.list.selectFolder(index)
                activity.play(clip, listOf(clip))
            }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            test(activity)
        }
    }

    // ActivityManager.AppTask.setExcludeFromRecents sets the flag on the task's base intent
    private fun excludedFromRecents(activity: MainActivity): Boolean? =
        activity.getSystemService(ActivityManager::class.java).appTasks.mapNotNull { runCatching { it.taskInfo }.getOrNull() }
            .firstOrNull { (if (Build.VERSION.SDK_INT >= 29) it.taskId else @Suppress("DEPRECATION") it.persistentId) == activity.taskId }
            ?.let { it.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0 }

    @Test
    @Covers(32)
    fun playingFromALaterFolderHidesM4FromRecentsUntilThePlayerCloses() = playFromFolder(1) { activity ->
        device.waitFor("out of Recents") { excludedFromRecents(activity) == true }

        device.onMain { activity.playback.seekTo(58_000L) }
        device.waitFor("the player to close to the list") { !activity.playerShown }
        device.waitFor("back in Recents") { excludedFromRecents(activity) == false }
        assertFalse("M4 stays open", device.onMain { activity.isFinishing })
    }

    @Test
    @Covers(32)
    fun playingFromTheFirstFolderKeepsM4InRecents() = playFromFolder(0) { activity ->
        assertEquals(false, device.onMain { excludedFromRecents(activity) })
    }

    private companion object {
        val FOLDERS = listOf(
            "content://com.android.externalstorage.documents/tree/primary%3AM4RecentsTestA",
            "content://com.android.externalstorage.documents/tree/primary%3AM4RecentsTestB",
        )
    }
}
