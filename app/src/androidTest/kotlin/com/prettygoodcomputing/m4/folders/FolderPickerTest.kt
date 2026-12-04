package com.prettygoodcomputing.m4.folders

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import java.util.regex.Pattern
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "+" on the Folders screen with the system's folder picker (DocumentsUI) on the emulator: a folder made for the test at
 * the top of the shared storage is opened and chosen, and comes back listed with read and write access kept. The
 * picker differs by Android version, so each step allows for the versions the nightly runs (API 27 and 36), and a
 * failure lists what the picker showed.
 */
@RunWith(AndroidJUnit4::class)
class FolderPickerTest {
    private val device = DeviceSupport()
    private val ui = UiDevice.getInstance(device.instrumentation)
    private val picker = Pattern.compile(".*documentsui")

    @Before
    fun setUp() {
        shell("mkdir -p $FOLDER_PATH")
        M4Application.folderSettings.setSelectedFolders(emptyList())
    }

    @After
    fun tearDown() {
        val resolver = device.context.contentResolver
        resolver.persistedUriPermissions.filter { isTestFolder(it.uri.toString()) }.forEach {
            resolver.releasePersistableUriPermission(it.uri, READ_WRITE)
        }
        shell("rm -r $FOLDER_PATH")
        M4Application.folderSettings.setSelectedFolders(emptyList())
    }

    @Test
    @Covers(41)
    fun plusPicksAFolderThatKeepsReadAndWriteAccess() {
        ActivityScenario.launch(FoldersActivity::class.java).use { scenario ->
            lateinit var activity: FoldersActivity
            scenario.onActivity { activity = it }
            click(By.desc("Add folder"), "M4's Add folder")

            pick(FOLDER_NAME)

            device.waitFor("the folder listed", { "${activity.model.folders.toList()}" }) {
                activity.model.folders.count(::isTestFolder) == 1 && activity.model.folders.size == 1
            }
            val folder = device.onMain { activity.model.folders.single() }
            device.waitFor("read and write access kept", { "${device.context.contentResolver.persistedUriPermissions}" }) {
                device.context.contentResolver.persistedUriPermissions.any {
                    it.uri.toString() == folder && it.isReadPermission && it.isWritePermission
                }
            }
        }
    }

    private fun isTestFolder(url: String): Boolean = Uri.decode(url).endsWith(":$FOLDER_NAME")

    // the folder opened from the storage's top, then chosen, and allowed where Android asks; the picker may open where
    // it was last left, so it goes to the storage first
    private fun pick(name: String) {
        find(By.pkg(picker), "the folder picker")
        openStorage()
        click(item(name), "$name in the storage's top folder")
        ui.wait(Until.gone(item(name)), LONG_WAIT)
        click(By.pkg(picker).text(Pattern.compile("(?i)(use this folder|select)")), "the picker's button to choose the folder")
        ui.wait(Until.findObject(By.text(Pattern.compile("(?i)allow"))), SHORT_WAIT)?.click()
        ui.wait(Until.gone(By.pkg(picker)), LONG_WAIT)
    }

    private fun item(name: String): BySelector = By.pkg(picker).res("android:id/title").text(name)

    // the storage, from the picker's places, where it goes by the device's name; Android 8 lists it only once "Show
    // internal storage" is picked from the menu
    private fun openStorage() {
        val names = listOfNotNull(Build.MODEL, Settings.Global.getString(device.context.contentResolver, Settings.Global.DEVICE_NAME))
        val storage = By.pkg(picker).res("android:id/title")
            .text(Pattern.compile(names.joinToString("|") { Pattern.quote(it) } + "|(?i)internal (shared )?storage"))
        click(By.desc("Show roots"), "the picker's places")
        ui.waitForIdle()
        if (!ui.wait(Until.hasObject(storage), SHORT_WAIT)) {
            ui.pressBack()
            click(By.desc("More options"), "the picker's menu")
            click(By.text(Pattern.compile("(?i)show internal storage")), "Show internal storage")
            click(By.desc("Show roots"), "the picker's places")
            ui.waitForIdle()
        }
        click(storage, "the storage in the picker's places")
    }

    // found again if the picker redraws it before the click lands, as its drawer does while it slides in
    private fun click(selector: BySelector, what: String) {
        repeat(CLICK_TRIES) {
            try {
                find(selector, what).click()
                return
            } catch (e: StaleObjectException) {
                ui.waitForIdle()
            }
        }
        find(selector, what).click()
    }

    private fun find(selector: BySelector, what: String): UiObject2 =
        ui.wait(Until.findObject(selector), LONG_WAIT) ?: throw AssertionError("no $what on screen: ${shownTexts()}")

    private fun shownTexts(): String = ui.findObjects(By.pkg(Pattern.compile(".*"))).mapNotNull { node ->
        listOfNotNull(node.text, node.contentDescription).joinToString("/").ifEmpty { null }
    }.joinToString(", ", prefix = "[", postfix = "]")

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(device.instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private companion object {
        const val FOLDER_NAME = "0M4PickerTest"
        const val FOLDER_PATH = "/sdcard/$FOLDER_NAME"
        const val SHORT_WAIT = 3_000L
        const val CLICK_TRIES = 3
        const val LONG_WAIT = 15_000L
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
