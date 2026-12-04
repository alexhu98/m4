package com.prettygoodcomputing.m4

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MainActivity's lifecycle on Robolectric, over M4Application's saved data: leaving the screen saves the changed
 * records, as K4's onPause and onUserLeaveHint. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityLifecycleTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val saved = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))
        compose.waitForIdle()
    }

    private fun savedPosition(url: String): String = saved.getString(url, "").orEmpty()

    // a change only in memory, as the player's tick leaves it between saves
    private fun changeUnsaved(position: Long) {
        val files = M4Application.fileItems
        files.update(FileItem(FILE))
        files.save()
        files.update(FileItem(FILE, position = position))
        assertFalse(savedPosition(FILE).contains("$position"))
    }

    @Test
    @Covers(86)
    fun pausingTheScreenSavesTheChangedRecords() {
        changeUnsaved(61_000L)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertTrue(savedPosition(FILE).contains("61000"))
    }

    @Test
    @Covers(86)
    fun leavingByHomeSavesBeforeTheScreenPauses() {
        changeUnsaved(62_000L)
        InstrumentationRegistry.getInstrumentation().callActivityOnUserLeaving(compose.activity)
        assertTrue(savedPosition(FILE).contains("62000"))
    }

    @Test
    @Covers(86)
    fun backInTheListSavesTheChangedRecords() {
        changeUnsaved(63_000L)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle()
        assertTrue(compose.activity.isFinishing)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue(savedPosition(FILE).contains("63000"))
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
        const val FILE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fa.mp4"
    }
}
