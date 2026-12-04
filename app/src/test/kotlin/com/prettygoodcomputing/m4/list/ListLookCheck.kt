package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderTotals
import com.prettygoodcomputing.m4.core.store.FreeSpace
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import com.prettygoodcomputing.m4.testing.FakeStreamingFolders
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the list as the S26 shows K4's (docs/reference/k4-s26-list.jpg): 1035 px high at 3.0 density and 2229 px
 * wide, the shot's width less its 110 px cutout strip on the left, which Robolectric doesn't draw; folder "t" with the
 * fifth of its rows selected, synthetic names, and the shot's free space. Only with -PlookCheck=<png path>, written
 * beside it as <name>-list.png, and with the drawer open as <name>-drawer.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w743dp-h345dp-land-xxhdpi")
class ListLookCheck {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun listOfAFolder() = render("list") { }

    // no shot of K4's drawer exists; this one is for step 22's look on the S26
    @Test
    fun theDrawerOpen() = render("drawer") {
        compose.onNodeWithContentDescription("Open navigation drawer").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun render(name: String, action: () -> Unit) {
        val out = System.getProperty("m4.lookCheck").orEmpty()
        assumeTrue(out.isNotEmpty())
        RuntimeEnvironment.setFontScale(S26_FONT_SCALE)
        val stores = SharedPreferencesStores(ApplicationProvider.getApplicationContext<Context>())
        val files = FileItemStore(stores) { NOW }
        val settings = FolderSettings(stores)
        val local = FakeLocalFolders()
        val folder = FakeLocalFolders.folder("Movies/t")
        val rows = listOf(
            Triple("Sample A 260217", 12L, FileItem("", position = 90_000, duration = 1_101_000)),
            Triple("Sample A 260218", 17L, FileItem("", duration = 1_496_000)),
            Triple("Sample A 260219", 4L, FileItem("", duration = 413_000)),
            Triple("Sample A 260220", 14L, FileItem("", duration = 1_304_000)),
            Triple("Sample B Show", 3337L, FileItem("", position = 2_276_000, duration = 10_987_000)),
            Triple("Sample C 101", 432L, FileItem("", position = 38_000, duration = 2_747_000)),
        )
        local.listings[folder] = rows.map { (name, size, item) ->
            val url = FakeLocalFolders.fileUrl(folder, "$name.mp4")
            files.update(item.copy(url = url))
            LocalFile(url, size * 1024 * 1024, NOW)
        }
        settings.setSelectedFolders(listOf(folder))
        settings.setLastSelectedItems(mapOf(folder to FakeLocalFolders.fileUrl(folder, "Sample B Show.mp4")))
        val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
        val freeSpace = FreeSpace { S26_FREE_SPACE }
        val lists = FileLists(files, settings, FileSorter(), local, FakeStreamingFolders(), log, freeSpace)
        val model = FolderListModel(
            settings, files, lists, { false }, CoroutineScope(Dispatchers.Main), EmptyCoroutineContext,
            { _, action -> action(); Cancelable { } },
        ) { NOW }
        compose.setContent {
            ListScreen(model, { LibraryText.formatFolderName(it) { _, _ -> "" } }, FolderTotals(files, lists, freeSpace), onExit = {})
        }
        compose.runOnIdle { model.resume(1L) }
        compose.waitForIdle()
        action()
        val bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        val list = File(out.removeSuffix(".png") + "-$name.png")
        list.apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("look check: ${bitmap.width} x ${bitmap.height} -> $list")
    }

    private companion object {
        const val NOW = 1_700_000_000_000L

        // K4's info lines in the shot step 54 px at 3.0 density: 14 sp at a font scale of about 1.1
        const val S26_FONT_SCALE = 1.1f

        // the shot's subtitle: 10.7G Free
        const val S26_FREE_SPACE = 11_489_037_517L
    }
}
