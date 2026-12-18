package com.prettygoodcomputing.m4.settings

import android.app.AlertDialog
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Switch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.ScreenToolbar
import com.prettygoodcomputing.m4.core.player.TimeProfile
import com.prettygoodcomputing.m4.core.remote.RemoteServer
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.core.streaming.ServerPaths
import com.prettygoodcomputing.m4.list.APP_BACKGROUND
import com.prettygoodcomputing.m4.list.TEXT_COLOR

const val STREAMING_SERVER_TAG = "streaming-server"
const val STREAMING_SERVER_SUMMARY_TAG = "streaming-server-summary"
const val AUTO_PLAY_TAG = "auto-play"
const val NIGHT_TIME_QUIET_MODE_TAG = "night-time-quiet-mode"
const val DAY_TIME_QUIET_MODE_TAG = "day-time-quiet-mode"
const val QUIET_MODE_VOLUME_TAG = "quiet-mode-volume"
const val QUIET_MODE_VOLUME_VALUE_TAG = "quiet-mode-volume-value"
const val REMOTE_CONTROL_TAG = "remote-control"
const val REMOTE_CONTROL_INFO_TAG = "remote-control-info"
const val REMOTE_CONTROL_INFO_SUMMARY_TAG = "remote-control-info-summary"

// K4's color_accent (the category's title) and text_color_secondary (a summary)
private val CATEGORY_COLOR = Color(0xFFAAAAAA)
private val SUMMARY_COLOR = Color(0xFFAAAAAA)

// the info row while Allow remote control is off, greyed as P5-D80's disabled menu item (P6-D35)
private const val DISABLED_ALPHA = 0.5f

/**
 * K4's Settings screen (SettingsActivity, root_preferences.xml): the toolbar with Up, then, 36 dp down, General's Enable
 * auto play, Audio's Night time and Day time quiet mode and Quiet mode volume, Remote Control's Allow remote control and
 * Address and pairing code, and Streaming's Streaming Server Path. The switches and the volume write K4's keys in
 * [preferences], the store the time profile and the media service's remote control server read. The address and the
 * pairing code are read once as the screen opens, as K4's; their row takes no tap and is greyed while Allow remote
 * control is off. The server path's summary is the setting, with the server in use on a second line when it names
 * backups; a tap edits it in K4's dialog, and OK saves it as typed.
 */
@Composable
fun SettingsScreen(
    preferences: KeyValueStore,
    value: () -> String,
    setValue: (String) -> Unit,
    activeServer: () -> String,
    remoteAddress: () -> String,
    pairingCode: () -> String,
    onUp: () -> Unit,
) {
    var setting by remember { mutableStateOf(value()) }
    var remoteControl by remember { mutableStateOf(preferences.getBoolean(RemoteServer.PREF_ENABLED, false)) }
    val address = remember { remoteAddress() }
    val code = remember { pairingCode() }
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
            Category(stringResource(R.string.pref_header_general))
            SwitchPreference(
                stringResource(R.string.pref_title_auto_play),
                stringResource(R.string.pref_description_auto_play),
                preferences,
                TimeProfile.AUTO_PLAY_ENABLED,
                TimeProfile.AUTO_PLAY_ENABLED_DEFAULT,
                AUTO_PLAY_TAG,
            )
            Category(stringResource(R.string.pref_header_audio))
            SwitchPreference(
                stringResource(R.string.pref_title_night_time_quiet_mode),
                stringResource(R.string.pref_description_night_time_quiet_mode),
                preferences,
                TimeProfile.NIGHT_TIME_QUIET_MODE_ENABLED,
                TimeProfile.NIGHT_TIME_QUIET_MODE_DEFAULT,
                NIGHT_TIME_QUIET_MODE_TAG,
            )
            SwitchPreference(
                stringResource(R.string.pref_title_day_time_quiet_mode),
                stringResource(R.string.pref_description_day_time_quiet_mode),
                preferences,
                TimeProfile.DAY_TIME_QUIET_MODE_ENABLED,
                TimeProfile.DAY_TIME_QUIET_MODE_DEFAULT,
                DAY_TIME_QUIET_MODE_TAG,
            )
            QuietModeVolume(
                stringResource(R.string.pref_title_quiet_mode_volume),
                stringResource(R.string.pref_description_quiet_mode_volume),
                preferences,
            )
            Category(stringResource(R.string.pref_header_remote_control))
            SwitchPreference(
                stringResource(R.string.pref_title_remote_control),
                stringResource(R.string.pref_description_remote_control),
                preferences,
                RemoteServer.PREF_ENABLED,
                false,
                REMOTE_CONTROL_TAG,
                onChange = { remoteControl = it },
            )
            InfoPreference(
                stringResource(R.string.pref_title_remote_control_info),
                stringResource(
                    R.string.pref_remote_control_info,
                    address.ifEmpty { stringResource(R.string.pref_remote_control_no_address) },
                    code,
                ),
                enabled = remoteControl,
            )
            Category(stringResource(R.string.pref_header_streaming))
            Preference(
                stringResource(R.string.pref_title_streaming_server),
                summary(setting, activeServer(), stringResource(R.string.pref_streaming_server_info)),
                Modifier.testTag(STREAMING_SERVER_TAG),
                summaryTag = STREAMING_SERVER_SUMMARY_TAG,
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
private fun Preference(title: String, summary: String, modifier: Modifier, summaryTag: String, onClick: () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = 72.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column {
            Title(title)
            if (summary.isNotEmpty()) Summary(summary, maxLines = 10, Modifier.testTag(summaryTag))
        }
    }
}

// An unselectable Preference with app:dependency, as preference_material.xml lays it out: no tap and no ripple. While
// enabled, Preference.onBindViewHolder gives an unselectable row's title the summary's colour (K4 on the API 36
// emulator: both #AAAAAA); while disabled, both at half alpha (P6-D35).
@Composable
private fun InfoPreference(title: String, summary: String, enabled: Boolean) {
    val color = if (enabled) SUMMARY_COLOR else SUMMARY_COLOR.copy(alpha = DISABLED_ALPHA)
    Box(
        Modifier
            .testTag(REMOTE_CONTROL_INFO_TAG)
            .semantics(mergeDescendants = true) { if (!enabled) disabled() }
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 72.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column {
            Title(title, color)
            Summary(summary, maxLines = 10, Modifier.testTag(REMOTE_CONTROL_INFO_SUMMARY_TAG), color)
        }
    }
}

// SwitchPreference in preference_material.xml: a tap anywhere on the row turns it over and writes it at once; the
// platform Switch in the widget frame, 16 dp past the text and 16 dp from the edge, takes no touch of its own
@Composable
private fun SwitchPreference(
    title: String,
    summary: String,
    preferences: KeyValueStore,
    key: String,
    default: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit = {},
) {
    var checked by remember { mutableStateOf(preferences.getBoolean(key, default)) }
    Row(
        Modifier
            .testTag(tag)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Switch) {
                checked = it
                preferences.edit { putBoolean(key, it) }
                onChange(it)
            }
            .padding(start = 72.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 16.dp)) {
            Title(title)
            Summary(summary, maxLines = 10)
        }
        AndroidView(
            factory = { context ->
                Switch(ContextThemeWrapper(context, R.style.SettingsWidgets)).apply {
                    isClickable = false
                    isFocusable = false
                    background = null
                    isChecked = checked
                }
            },
            modifier = Modifier.padding(start = 16.dp),
            update = { it.isChecked = checked },
        )
    }
}

// SeekBarPreference in preference_widget_seekbar_material.xml, 1-100 with its value shown: the title and summary, then
// the platform SeekBar (15 dp above and below) and the value at the right (at least 36 dp, 8 dp past the bar), 16 dp in
// from the row's end. The value follows a drag, which is written when the finger lifts (updatesContinuously off); a
// key's step is written at once. The bar's ends reach the column's edges, the thumb drawn past them as K4's
// clipChildren="false" lets it.
@Composable
private fun QuietModeVolume(title: String, summary: String, preferences: KeyValueStore) {
    val stored = preferences.getInt(TimeProfile.QUIET_MODE_VOLUME, TimeProfile.QUIET_MODE_VOLUME_DEFAULT)
    var saved by remember { mutableIntStateOf(stored.coerceIn(TimeProfile.QUIET_MODE_VOLUME_MIN, TimeProfile.QUIET_MODE_VOLUME_MAX)) }
    var shown by remember { mutableIntStateOf(saved) }
    fun save(value: Int) {
        shown = value
        if (value == saved) return
        saved = value
        preferences.edit { putInt(TimeProfile.QUIET_MODE_VOLUME, value) }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 72.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Title(title)
        Summary(summary, maxLines = 4)
        Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            AndroidView(
                factory = { context ->
                    val density = context.resources.displayMetrics.density
                    val vertical = (SEEK_BAR_PADDING_VERTICAL * density).toInt()
                    val overhang = (SEEK_BAR_THUMB_OVERHANG * density).toInt()
                    SeekBar(ContextThemeWrapper(context, R.style.SettingsWidgets)).apply {
                        min = TimeProfile.QUIET_MODE_VOLUME_MIN
                        max = TimeProfile.QUIET_MODE_VOLUME_MAX
                        progress = saved
                        setPadding(overhang, vertical, overhang, vertical)
                        background = null
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            private var tracking = false

                            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                                if (fromUser && !tracking) save(progress) else shown = progress
                            }

                            override fun onStartTrackingTouch(bar: SeekBar) {
                                tracking = true
                            }

                            override fun onStopTrackingTouch(bar: SeekBar) {
                                tracking = false
                                save(bar.progress)
                            }
                        })
                    }
                },
                modifier = Modifier
                    .testTag(QUIET_MODE_VOLUME_TAG)
                    .weight(1f)
                    .layout { measurable, constraints ->
                        val overhang = SEEK_BAR_THUMB_OVERHANG.dp.roundToPx()
                        val wide = constraints.maxWidth + 2 * overhang
                        val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                        layout(constraints.maxWidth, placeable.height) { placeable.place(-overhang, 0) }
                    },
            )
            Text(
                shown.toString(),
                modifier = Modifier
                    .testTag(QUIET_MODE_VOLUME_VALUE_TAG)
                    .widthIn(min = 36.dp)
                    .padding(start = 8.dp),
                style = TextStyle(color = TEXT_COLOR, fontSize = 16.sp, textAlign = TextAlign.End),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Title(title: String, color: Color = TEXT_COLOR) {
    Text(title, style = TextStyle(color = color, fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Summary(summary: String, maxLines: Int, modifier: Modifier = Modifier, color: Color = SUMMARY_COLOR) {
    Text(summary, modifier = modifier, style = TextStyle(color = color, fontSize = 14.sp), maxLines = maxLines)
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

// preference_seekbar_padding_vertical; past each end of the bar, room for half of the platform's thumb
private const val SEEK_BAR_PADDING_VERTICAL = 15
private const val SEEK_BAR_THUMB_OVERHANG = 12
