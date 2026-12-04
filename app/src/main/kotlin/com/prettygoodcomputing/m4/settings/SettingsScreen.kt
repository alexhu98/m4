package com.prettygoodcomputing.m4.settings

import android.app.AlertDialog
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.widget.doAfterTextChanged
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.ScreenToolbar
import com.prettygoodcomputing.m4.core.streaming.ServerPaths
import com.prettygoodcomputing.m4.list.APP_BACKGROUND
import com.prettygoodcomputing.m4.list.TEXT_COLOR

const val STREAMING_SERVER_TAG = "streaming-server"
const val STREAMING_SERVER_SUMMARY_TAG = "streaming-server-summary"

// K4's color_accent (the category's title) and text_color_secondary (a summary)
private val CATEGORY_COLOR = Color(0xFFAAAAAA)
private val SUMMARY_COLOR = Color(0xFFAAAAAA)

/**
 * K4's Settings screen (SettingsActivity, root_preferences.xml), with only what Phase 2 ports: the toolbar with Up, then,
 * 36 dp down, the Streaming category and its Streaming Server Path. Its summary is the setting, with the server in use
 * on a second line when it names backups; a tap edits it in K4's dialog, and OK saves it as typed. The other
 * categories come with their rows.
 */
@Composable
fun SettingsScreen(value: () -> String, setValue: (String) -> Unit, activeServer: () -> String, onUp: () -> Unit) {
    var setting by remember { mutableStateOf(value()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .background(APP_BACKGROUND)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        ScreenToolbar(stringResource(R.string.title_activity_settings), onUp = onUp)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(36.dp))
            Category(stringResource(R.string.pref_header_streaming))
            Preference(
                stringResource(R.string.pref_title_streaming_server),
                summary(setting, activeServer(), stringResource(R.string.pref_streaming_server_info)),
                Modifier.testTag(STREAMING_SERVER_TAG),
            ) {
                typed = setting
                editing = true
            }
        }
    }
    if (editing) {
        EditDialog(
            stringResource(R.string.pref_title_streaming_server),
            stringResource(R.string.pref_dialog_streaming_server),
            typed,
            onTextChange = { typed = it },
            onDismiss = { editing = false },
        ) {
            editing = false
            setValue(it)
            setting = it
        }
    }
}

// getStreamingServerInfo: the setting, and the server in use when there are backups
private fun summary(setting: String, active: String, format: String): String = when (ServerPaths.parse(setting).size > 1) {
    true -> format.format(setting, active)
    false -> setting
}

// preference_category_material.xml: 16 dp above, the title past the icon's 56 dp at 72 dp, Body2 in the accent colour
@Composable
private fun Category(title: String) {
    Text(
        title,
        modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
        style = TextStyle(color = CATEGORY_COLOR, fontSize = 14.sp, fontWeight = FontWeight.Medium),
    )
}

// preference_material.xml: at least 48 dp high, the title (16 sp) over its summary (14 sp) at 72 dp, 16 dp above and
// below; an empty summary is hidden
@Composable
private fun Preference(title: String, summary: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = 72.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column {
            Text(title, style = TextStyle(color = TEXT_COLOR, fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.isNotEmpty()) {
                Text(
                    summary,
                    modifier = Modifier.testTag(STREAMING_SERVER_SUMMARY_TAG),
                    style = TextStyle(color = SUMMARY_COLOR, fontSize = 14.sp),
                    maxLines = 10,
                )
            }
        }
    }
}

// EditTextPreference's dialog, a platform AlertDialog as K4's: the title, its message, one line to edit, focused with
// the keyboard up and the cursor at its end, Cancel and OK; gone with the screen, and back with the text as typed
// after a turn
@Composable
private fun EditDialog(
    title: String,
    message: String,
    text: String,
    onTextChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val context = LocalContext.current
    val dismiss by rememberUpdatedState(onDismiss)
    val save by rememberUpdatedState(onSave)
    val change by rememberUpdatedState(onTextChange)
    DisposableEffect(context) {
        val padding = (DIALOG_FIELD_PADDING * context.resources.displayMetrics.density).toInt()
        val field = EditText(context).apply {
            isSingleLine = true
            setText(text)
            setSelection(text.length)
            doAfterTextChanged { change(it?.toString().orEmpty()) }
        }
        val frame = FrameLayout(context).apply {
            setPadding(padding, 0, padding, 0)
            addView(field)
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(message)
            .setView(frame)
            .setPositiveButton(android.R.string.ok) { _, _ -> save(field.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { dismiss() }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        field.requestFocus()
        dialog.show()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}

// abc_dialog_padding_material
private const val DIALOG_FIELD_PADDING = 24
