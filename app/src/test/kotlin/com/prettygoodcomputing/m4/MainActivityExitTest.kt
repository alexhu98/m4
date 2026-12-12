package com.prettygoodcomputing.m4

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.list.DRAWER_TAG
import com.prettygoodcomputing.m4.player.PlaybackService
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
 * MainActivity's list with no folder on Robolectric, over M4Application's saved data: the drawer's Exit saves with
 * deleted records dropped and closes M4, Back closes the open drawer and then the screen, and in split screen the
 * service's zero-volume pause closes M4 keeping deleted records. File names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class MainActivityExitTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val saved = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(FileItemStore.FILE_ITEMS, Context.MODE_PRIVATE)

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))
        compose.waitForIdle()
    }

    private fun openDrawer() {
        compose.onNodeWithContentDescription("Open navigation drawer").performClick()
        idle()
        compose.onNodeWithTag(DRAWER_TAG).assertIsDisplayed()
    }

    @Test
    @Covers(35)
    fun exitSavesDropsDeletedRecordsAndClosesM4() {
        val files = M4Application.fileItems
        files.update(FileItem(GONE, deleted = true))
        files.update(FileItem(KEPT))
        files.save()
        assertTrue(saved.contains(GONE))
        files.update(FileItem(KEPT, position = 60_000))

        openDrawer()
        compose.onNodeWithText("Exit").performClick()
        idle()
        assertTrue("M4 closes", compose.activity.isFinishing)
        assertFalse("the deleted record is dropped", saved.contains(GONE))
        assertTrue("the change is saved", saved.getString(KEPT, "")!!.contains("60000"))
    }

    @Test
    @Covers(36)
    fun backClosesTheOpenDrawerThenM4sScreen() {
        openDrawer()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle()
        compose.onNodeWithTag(DRAWER_TAG).assertIsNotDisplayed()
        assertFalse(compose.activity.isFinishing)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        idle()
        assertTrue(compose.activity.isFinishing)
    }

    @Test
    @Covers(133)
    fun inSplitScreenTheScreenSaysSoAndAZeroVolumePauseClosesM4KeepingDeletedRecords() {
        val files = M4Application.fileItems
        files.update(FileItem(GONE, deleted = true))
        files.save()
        val screen = checkNotNull(PlaybackService.screen)
        assertFalse(screen.isWindowed)
        compose.runOnUiThread { shadowOf(compose.activity).setInMultiWindowMode(true) }
        assertTrue(screen.isWindowed)

        compose.runOnUiThread { screen.zeroVolume() }
        idle()

        assertTrue("M4 closes", compose.activity.isFinishing)
        assertTrue("as K4's exitApp()", saved.contains(GONE))
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
        const val GONE = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fgone.mp4"
        const val KEPT = "content://com.android.externalstorage.documents/tree/primary%3Au/document/primary%3Au%2Fkept.mp4"
    }
}
