package com.prettygoodcomputing.m4.folders

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.settings.SettingsScreen
import com.prettygoodcomputing.m4.testing.FakeLocalFolders
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the Folders screen as the S26 shows K4's (docs/reference/k4-s26-folders.jpg), at ListLookCheck's size and
 * font scale: three local folders and three on a documentation address, with Discover showing. Only with
 * -PlookCheck=<png path>, written beside it as <name>-folders.png; Settings, which has no shot, as <name>-settings.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w743dp-h345dp-land-xxhdpi")
class FoldersLookCheck {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theFoldersScreen() {
        val server = "http://192.0.2.1:8003/"
        val folders = listOf("t", "u", "v").map { FakeLocalFolders.folder(it) } +
            listOf("astream", "bstream", "cstream").map { FolderUrls.encodeStreamingFolderName(server + it, it) }
        val model = FoldersModel(folders) { folders.takeLast(1) }
        render("folders") {
            FoldersScreen(model, { LibraryText.formatFolderName(it) { _, _ -> "" } }, onAdd = {}, onClose = {})
        }
    }

    @Test
    fun theSettingsScreen() = render("settings") {
        SettingsScreen(M4Application.preferences, { "http://192.0.2.1:8003/" }, {}, { "" }, { "192.0.2.20:8766" }, { "123456" }, onUp = {})
    }

    private fun render(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val out = System.getProperty("m4.lookCheck").orEmpty()
        assumeTrue(out.isNotEmpty())
        RuntimeEnvironment.setFontScale(S26_FONT_SCALE)
        compose.setContent(content)
        compose.waitForIdle()
        val bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        val file = File(out.removeSuffix(".png") + "-$name.png")
        file.apply { parentFile?.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("look check: ${bitmap.width} x ${bitmap.height} -> $file")
    }

    private companion object {
        const val S26_FONT_SCALE = 1.1f
    }
}
