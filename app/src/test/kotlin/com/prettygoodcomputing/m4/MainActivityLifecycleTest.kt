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

    private fun savedRecord(url: String): String = saved.getString(url, "").orEmpty()

    private fun positionField(position: Long): String = "\"position\":$position"

    // a change only in memory, as the player's tick leaves it between saves, and a record deleted since its last save
    private fun changeUnsaved(position: Long) {
        val files = M4Application.fileItems
        files.update(FileItem(FILE, position = 1_000L))
        files.update(FileItem(GONE, position = 1_000L))
        files.save()
        files.update(FileItem(FILE, position = position))
        files.update(FileItem(GONE, position = 1_000L, deleted = true))
        assertFalse(savedRecord(FILE).contains(positionField(position)))
        assertFalse(savedRecord(GONE).contains(DELETED_FIELD))
    }

    private fun assertSavedKeepingDeleted(position: Long) {
        assertTrue("the change saved", savedRecord(FILE).contains(positionField(position)))
        assertTrue("the deleted record kept", savedRecord(GONE).contains(DELETED_FIELD))
    }

    @Test
    @Covers(86)
    fun pausingTheScreenSavesTheChangedRecords() {
        changeUnsaved(61_000L)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertSavedKeepingDeleted(61_000L)
    }

    @Test
    @Covers(86)
    fun leavingByHomeSavesBeforeTheScreenPauses() {
        changeUnsaved(62_000L)
        InstrumentationRegistry.getInstrumentation().callActivityOnUserLeaving(compose.activity)
        assertSavedKeepingDeleted(62_000L)
    }

    @Test
    @Covers(86)
    fun backInTheListSavesTheChangedRecords() {
        changeUnsaved(63_000L)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle()
        assertTrue(compose.activity.isFinishing)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertSavedKeepingDeleted(63_000L)
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
        const val FILE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fa.mp4"
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fb.mp4"
        const val DELETED_FIELD = "\"deleted\":true"
    }
}
