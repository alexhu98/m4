package com.prettygoodcomputing.m4.remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** K4 Remote's look: dim grey on black, at the minimum brightness of a dark bedroom. */
object RemoteColors {
    val text = Color(0xFF616161)
    val divider = Color(0xFF303030)
    val primary = Color(0xFF0088FF)
}

/** K4 Remote's MaterialComponents text sizes and spacing, with TextView's padding above and below each line. */
object RemoteText {
    private val textView = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = true))
    val caption = textView.copy(fontSize = 12.sp, letterSpacing = 0.0333333333.em)
    val headline6 = textView.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.0125.em)
    val time = textView.copy(fontSize = 24.sp, letterSpacing = 0.0073529412.em, fontFeatureSettings = "tnum")
    val body1 = textView.copy(fontSize = 16.sp, letterSpacing = 0.03125.em)
    val body2 = textView.copy(fontSize = 14.sp, letterSpacing = 0.0178571429.em)
    val clock = body2.copy(fontFeatureSettings = "tnum")
    val button = textView.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.0892857143.em)
}

@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = RemoteColors.primary, onPrimary = Color.White, secondary = RemoteColors.primary),
        content = content,
    )
}

/** A black eyes-free gesture pad, with a small menu button on top of it. */
@Composable
fun RemoteScreen(model: RemoteModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.displayCutout)
    ) {
        Pad(model) {
            if (!model.covered) {
                PadContent(model)
            }
        }
        if (!model.covered) {
            MenuButton(model, Modifier.align(Alignment.TopEnd))
        }
    }
    if (model.connectionDialogShown) {
        ConnectionDialog(model)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Pad(model: RemoteModel, content: @Composable () -> Unit) {
    val touches = remember(model) { PadTouches(model.pad) }
    DisposableEffect(touches) {
        onDispose { touches.release() }
    }
    Box(
        Modifier
            .fillMaxSize()
            .testTag(PAD_TAG)
            .onSizeChanged { model.pad.height = it.height.toFloat() }
            .pointerInteropFilter { touches.onTouch(it) }
    ) {
        content()
    }
}

@Composable
private fun PadContent(model: RemoteModel) {
    Box(Modifier.fillMaxSize()) {
        // the line between the Forward part on top, which holds the status, and the Back part below, 1.3 : 1 like
        // GesturePad.FORWARD_PART
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(FORWARD_WEIGHT)
                    .padding(start = 32.dp, end = 32.dp, bottom = 16.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Status(model, Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                Spacer(Modifier.weight(1f))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .testTag(DIVIDER_TAG)
                    .background(RemoteColors.divider)
            )
            Spacer(Modifier.weight(1f))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .padding(horizontal = 32.dp)
        ) {
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(16.dp))
            AnimatedVisibility(
                visible = model.hintShown,
                Modifier.weight(1f),
                enter = EnterTransition.None,
                exit = fadeOut(tween(RemoteModel.HINT_FADE_DURATION)),
            ) {
                Text(model.hint, color = RemoteColors.text, style = RemoteText.body2)
            }
        }
        Text(
            model.clockText,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            color = RemoteColors.text,
            style = RemoteText.clock,
        )
    }
}

@Composable
private fun Status(model: RemoteModel, modifier: Modifier) {
    Column(modifier) {
        Text(model.connection, color = RemoteColors.text, style = RemoteText.caption)
        // with nothing playing the empty lines take no room
        if (model.title.isNotEmpty()) {
            Text(
                model.title,
                Modifier.padding(top = 8.dp),
                color = RemoteColors.text,
                style = RemoteText.headline6,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (model.duration.isNotEmpty()) {
            Text(model.duration, Modifier.padding(top = 4.dp), color = RemoteColors.text, style = RemoteText.time)
        }
        if (model.playState.isNotEmpty()) {
            Text(model.playState, color = RemoteColors.text, style = RemoteText.body1)
        }
    }
}

// a corner away from where taps land, dim like the rest of the pad
@Composable
private fun MenuButton(model: RemoteModel, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.padding(16.dp)) {
        // MaterialComponents' outlined button: 48 dp to touch, 36 dp to see
        Box(
            Modifier
                .clickable(interactionSource, indication = null, role = Role.Button) { expanded = true }
                .padding(vertical = 6.dp)
                .height(36.dp)
                .clip(shape)
                .indication(interactionSource, ripple())
                .border(1.dp, RemoteColors.text, shape)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.menu).uppercase(), color = RemoteColors.text, style = RemoteText.button)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.pause_when_idle)) },
                onClick = {
                    expanded = false
                    model.togglePauseWhenIdle()
                },
                trailingIcon = { Checkbox(checked = model.pauseWhenIdleChecked, onCheckedChange = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.connection)) },
                onClick = {
                    expanded = false
                    model.showConnectionDialog()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.find_again)) },
                onClick = {
                    expanded = false
                    model.findAgain()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.exit)) },
                onClick = {
                    expanded = false
                    model.exit()
                },
            )
        }
    }
}

@Composable
private fun ConnectionDialog(model: RemoteModel) {
    var pairingCode by rememberSaveable { mutableStateOf(model.savedPairingCode) }
    var address by rememberSaveable { mutableStateOf(model.savedAddress) }
    AlertDialog(
        onDismissRequest = { model.dismissConnectionDialog() },
        title = { Text(stringResource(R.string.connection)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.connection_message))
                OutlinedTextField(
                    value = pairingCode,
                    onValueChange = { pairingCode = RemoteSettings.filterPairingCode(it) },
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    label = { Text(stringResource(R.string.pairing_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    label = { Text(stringResource(R.string.address)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { model.saveConnection(pairingCode, address) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = { model.dismissConnectionDialog() }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private const val FORWARD_WEIGHT = 1.3f
const val PAD_TAG = "pad"
const val DIVIDER_TAG = "divider"
