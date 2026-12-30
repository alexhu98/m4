package com.prettygoodcomputing.m4

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.player.PlaybackService
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The screen turning off on Robolectric: it closes M4 from the list and from behind another screen keeping deleted
 * records, and from the player dropping them as Back does; it leaves a screen a push is already finishing alone, and a
 * broadcast that comes with the screen on again does nothing (ScreenOffTest on a device). The player shows connecting
 * to a service that never answers, so no file plays in it. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityScreenOffTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val saved = context.getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)

    private val activity: MainActivity
        get() = compose.activity

    @Before
    fun setUp() {
        shadowOf(context).setComponentNameAndServiceForBindService(ComponentName(context, PlaybackService::class.java), Binder())
        M4Application.fileItems.update(FileItem(GONE, deleted = true))
        M4Application.fileItems.save()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))
        compose.waitForIdle()
    }

    private fun broadcastScreenOff(screenOn: Boolean = false) {
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(screenOn)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
    }

    @Test
    @Covers(296)
    fun fromTheListItClosesM4KeepingDeletedRecords() {
        broadcastScreenOff()

        assertTrue("M4 closes", activity.isFinishing)
        assertTrue("the deleted record is kept", saved.contains(GONE))
    }

    @Test
    @Covers(296)
    fun fromBehindAnotherScreenItClosesM4() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(activity.isFinishing)

        broadcastScreenOff()

        assertTrue("M4 closes", activity.isFinishing)
    }

    @Test
    @Covers(296)
    fun fromThePlayerItClosesM4DroppingDeletedRecordsAsBackDoes() {
        compose.runOnUiThread { activity.play(PLAYED, listOf(PLAYED)) }
        idle()
        assertTrue(activity.playerShown)

        broadcastScreenOff()

        assertTrue("M4 closes", activity.isFinishing)
        assertFalse("the deleted record is dropped", saved.contains(GONE))
    }

    @Test
    @Covers(296)
    fun aBroadcastThatComesWithTheScreenOnAgainLeavesM4Open() {
        broadcastScreenOff(screenOn = true)

        assertFalse(activity.isFinishing)
    }

    @Test
    @Covers(296)
    fun aScreenAlreadyFinishingIsNotExitedAgain() {
        compose.runOnUiThread {
            activity.finish()
            M4Application.fileItems.update(FileItem(PLAYED, position = 60_000))
            shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
        }

        assertFalse("no exit, which would save and stop the service", saved.contains(PLAYED))
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"
        const val PLAYED = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fplayed.mp4"
    }
}
