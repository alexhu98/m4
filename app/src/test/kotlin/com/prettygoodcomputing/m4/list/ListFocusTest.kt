package com.prettygoodcomputing.m4.list

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.player.MediaButton
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.player.ClockTimers
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import java.time.Duration
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * The list's focus on Robolectric, in touch mode as on a phone: when M4's view first lays out with no width, Android won't
 * focus it, so the list's first focus request fails; the list asks again as the window gains the focus and once it has
 * a width, whichever comes last, and the media keys reach it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class ListFocusTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores) { NOW }
    private val settings = FolderSettings(stores)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val freeSpace = FreeSpace { 0L }
    private val lists = FileLists(files, settings, FileSorter(), FakeLocalFolders(), FakeStreamingFolders(), log, freeSpace)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val pressed = mutableListOf<MediaButton>()

    @After
    fun cancelScope() {
        scope.cancel()
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SETTLE_MILLIS))

    private fun showWithNoWidth(): Pair<ActivityController<ComponentActivity>, ComposeView> {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        val model = FolderListModel(settings, files, lists, { false }, scope, EmptyCoroutineContext, ClockTimers()) { NOW }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = controller.get()
        val view = ComposeView(activity).apply {
            setContent {
                ListScreen(
                    model,
                    { LibraryText.formatFolderName(it) { _, _ -> "" } },
                    FolderTotals(files, lists, freeSpace),
                    onExit = {},
                    onMediaButton = { button, _ -> pressed += button },
                )
            }
        }
        activity.setContentView(FrameLayout(activity).apply { addView(view, FrameLayout.LayoutParams(0, MATCH_PARENT)) })
        controller.start().resume().visible()
        idle()
        assertFalse("a view with no width takes no focus", view.hasFocus())
        return controller to view
    }

    private fun pressStop(activity: ComponentActivity) {
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
        idle()
    }

    @Test
    fun aListFirstLaidOutWithNoWidthTakesTheMediaKeysOnceTheWindowHasTheFocus() {
        val (controller, view) = showWithNoWidth()

        view.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        idle()
        controller.windowFocusChanged(true)
        idle()
        pressStop(controller.get())

        assertEquals(listOf(MediaButton.STOP), pressed)
    }

    @Test
    fun aListWhoseWindowHasTheFocusBeforeItsWidthTakesTheMediaKeysOnceItHasAWidth() {
        val (controller, view) = showWithNoWidth()

        controller.windowFocusChanged(true)
        idle()
        assertFalse("a view with no width takes no focus", view.hasFocus())
        view.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        idle()
        pressStop(controller.get())

        assertEquals(listOf(MediaButton.STOP), pressed)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val SETTLE_MILLIS = 1_000L
    }
}
