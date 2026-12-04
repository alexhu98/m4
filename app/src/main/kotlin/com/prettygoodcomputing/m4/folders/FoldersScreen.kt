package com.prettygoodcomputing.m4.folders

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.ScreenToolbar
import com.prettygoodcomputing.m4.ToolbarIconButton
import com.prettygoodcomputing.m4.actionBarHeight
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.floatingButtonBorder
import com.prettygoodcomputing.m4.list.APP_BACKGROUND
import com.prettygoodcomputing.m4.list.SELECTION_BACKGROUND
import com.prettygoodcomputing.m4.list.TEXT_COLOR
import com.prettygoodcomputing.m4.list.TEXT_VIEW_PADDING
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

const val FOLDER_ROW_TAG = "folder-row"
const val FOLDER_HANDLE_TAG = "folder-handle"
const val DISCOVER_BUTTON_TAG = "discover-button"
const val DELETE_BUTTON_TAG = "delete-button"
const val END_SELECTION_TAG = "end-selection"
const val ADD_FOLDER_TAG = "add-folder"

// the dark theme's colorBackground, which AppCompat's action mode bar takes
private val SELECTION_BAR_BACKGROUND = Color(0xFF303030)

// Theme.Material's list_divider_material: colorForeground at list_divider_opacity_material, 1 px
private val FOLDER_DIVIDER = Color(0x1FFFFFFF)

// K4's floating_action_button_background_color
private val ADD_BUTTON_BACKGROUND = Color(0xFF222222)

// ItemTouchHelper's swipe and drag: a fling left faster than 120 dp/s or past half the row removes it, in 250 ms; a
// drag scrolls the list by up to 20 dp a frame while the row is past its edge
private const val SWIPE_THRESHOLD = 0.5f
private val SWIPE_ESCAPE_VELOCITY = 120.dp
private const val SWIPE_ANIMATION_MILLIS = 250
private val MAX_DRAG_SCROLL = 20.dp

/**
 * K4's Folders screen (SelectedFoldersActivity and its fragment): the toolbar with Up and, once the server has
 * answered with folders, Discover; the folders, each with its name over its folder or server link, dragged by its
 * handle to reorder and swiped left to remove; a tap selects one and turns the toolbar into its selection bar, with
 * Done and Delete, where ending the selection closes the screen; "+" asks for a folder with the picker (onAdd).
 */
@Composable
fun FoldersScreen(model: FoldersModel, folderName: (String) -> String, onAdd: () -> Unit, onClose: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(APP_BACKGROUND)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (model.selecting) {
                SelectionBar(onDone = onClose, onDelete = { if (model.delete()) onClose() })
            } else {
                ScreenToolbar(stringResource(R.string.title_activity_folders), onUp = onClose) {
                    if (model.streamingFolders.isNotEmpty()) {
                        ToolbarIconButton(
                            painterResource(R.drawable.ic_menu_discover),
                            stringResource(R.string.action_discover),
                            DISCOVER_BUTTON_TAG,
                            model::discover,
                        )
                    }
                }
            }
            FolderRows(model, folderName, onClose)
        }
        AddButton(onAdd, Modifier.align(Alignment.BottomEnd))
    }
}

// AppCompat's action mode bar over the toolbar: Done (its back arrow) at the start, Delete at the end
@Composable
private fun SelectionBar(onDone: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(actionBarHeight())
            .background(SELECTION_BAR_BACKGROUND),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(56.dp)
                .fillMaxHeight()
                .clickable(onClick = onDone)
                .padding(start = 12.dp)
                .testTag(END_SELECTION_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_navigate_up),
                contentDescription = stringResource(R.string.action_mode_done),
                modifier = Modifier.size(24.dp),
            )
        }
        Box(Modifier.weight(1f))
        ToolbarIconButton(painterResource(R.drawable.ic_menu_delete), stringResource(R.string.action_delete), DELETE_BUTTON_TAG, onDelete)
    }
}

// the RecyclerView, 16 dp in from each side, with a divider under each row
@Composable
private fun FolderRows(model: FoldersModel, folderName: (String) -> String, onClose: () -> Unit) {
    val scroll = rememberScrollState()
    val drag = remember(model) { FolderDrag(model) }
    var viewport by remember { mutableFloatStateOf(0f) }
    val maxScroll = with(LocalDensity.current) { MAX_DRAG_SCROLL.toPx() }
    LaunchedEffect(drag.folder) {
        if (drag.folder == null) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            val over = drag.overshoot(scroll, viewport)
            if (over != 0f) drag.by(scroll.scrollBy(over.coerceIn(-maxScroll, maxScroll)))
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it.height.toFloat() }
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
    ) {
        for (folder in model.folders) {
            key(folder) {
                val dragging = drag.folder == folder
                Column(
                    Modifier
                        .onSizeChanged { drag.heights[folder] = it.height }
                        .then(if (dragging) Modifier.zIndex(1f).offset { IntOffset(0, drag.offset.roundToInt()) } else Modifier),
                ) {
                    FolderRow(
                        folder,
                        folderName(folder),
                        highlighted = dragging || folder == model.selectedItem,
                        drag,
                        onTap = { if (model.tap(folder)) onClose() },
                        onSwiped = { model.remove(folder) },
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(with(LocalDensity.current) { 1.toDp() })
                            .background(FOLDER_DIVIDER),
                    )
                }
            }
        }
    }
}

// fragment_selected_folder.xml: the handle 8 dp in, then the name (18 sp) over the folder or the server link (16 sp)
@Composable
private fun FolderRow(
    folder: String,
    name: String,
    highlighted: Boolean,
    drag: FolderDrag,
    onTap: () -> Unit,
    onSwiped: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var swipe by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.toFloat() }
            .offset { IntOffset(swipe.roundToInt(), 0) }
            .background(if (highlighted || swipe != 0f) SELECTION_BACKGROUND else APP_BACKGROUND)
            .draggable(
                rememberDraggableState { delta -> swipe = (swipe + delta).coerceAtMost(0f) },
                Orientation.Horizontal,
                onDragStopped = { velocity ->
                    val escape = with(density) { SWIPE_ESCAPE_VELOCITY.toPx() }
                    val gone = velocity <= -escape || swipe < -width * SWIPE_THRESHOLD
                    scope.launch {
                        animate(swipe, if (gone) -width else 0f, animationSpec = tween(SWIPE_ANIMATION_MILLIS)) { value, _ ->
                            swipe = value
                        }
                        if (gone) onSwiped()
                    }
                },
            )
            .clickable(interactionSource = null, indication = null, onClick = onTap)
            .semantics { selected = highlighted }
            .testTag("$FOLDER_ROW_TAG:$folder"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Handle(folder, drag)
        Column(Modifier.padding(start = 8.dp)) {
            Text(name, style = TextStyle(color = TEXT_COLOR, fontSize = 18.sp, platformStyle = TEXT_VIEW_PADDING))
            Text(
                if (FolderUrls.isStreamingLink(folder)) FolderUrls.parseStreamingFolderUrl(folder) else folder,
                style = TextStyle(color = TEXT_COLOR, fontSize = 16.sp, platformStyle = TEXT_VIEW_PADDING),
            )
        }
    }
}

// the handle starts a drag as soon as it's touched, as K4's touch listener calls startDrag on ACTION_DOWN; the touch is
// the drag's, so it neither taps nor swipes the row
@Composable
private fun Handle(folder: String, drag: FolderDrag) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val description = stringResource(R.string.drag_handle)
    Box(
        Modifier
            .padding(start = 8.dp)
            .onGloballyPositioned { coordinates = it }
            .pointerInput(folder) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var lastY = coordinates?.localToRoot(down.position)?.y ?: 0f
                    val started = drag.start(folder)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            val y = coordinates?.localToRoot(change.position)?.y ?: lastY
                            if (started) drag.by(y - lastY)
                            lastY = y
                        }
                    } finally {
                        if (started) drag.end()
                    }
                }
            }
            .semantics { contentDescription = description }
            .testTag("$FOLDER_HANDLE_TAG:$folder"),
    ) {
        Image(painterResource(R.drawable.ic_reorder), contentDescription = null, modifier = Modifier.size(24.dp))
    }
}

/**
 * ItemTouchHelper's drag: the row follows the finger, and swaps with the next row once its bottom passes that row's
 * bottom, or with the one before once its top passes that row's top, one neighbour at a time.
 */
private class FolderDrag(private val model: FoldersModel) {
    var folder by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    val heights = mutableMapOf<String, Int>()

    fun start(folder: String): Boolean {
        if (this.folder != null) return false
        this.folder = folder
        offset = 0f
        return true
    }

    fun end() {
        folder = null
        offset = 0f
    }

    fun by(dy: Float) {
        val dragged = folder ?: return
        offset += dy
        while (true) {
            val index = model.folders.indexOf(dragged)
            if (index < 0) return
            val next = model.folders.getOrNull(index + 1)?.let { heights[it] }
            val previous = model.folders.getOrNull(index - 1)?.let { heights[it] }
            when {
                offset > 0 && next != null && offset > next -> {
                    model.swap(index, index + 1)
                    offset -= next
                }
                offset < 0 && previous != null && offset < -previous -> {
                    model.swap(index, index - 1)
                    offset += previous
                }
                else -> return
            }
        }
    }

    // how far the dragged row is past the top or bottom of what shows, in px
    fun overshoot(scroll: ScrollState, viewport: Float): Float {
        val dragged = folder ?: return 0f
        val top = model.folders.takeWhile { it != dragged }.sumOf { heights[it] ?: 0 } + offset
        val bottom = top + (heights[dragged] ?: 0)
        return when {
            top < scroll.value -> top - scroll.value
            bottom > scroll.value + viewport -> bottom - scroll.value - viewport
            else -> 0f
        }
    }
}

// K4's fab_add: a 56 dp round button 32 dp from the bottom right, with Material's light ring at its edge, at
// Material's 6 dp elevation that rises to 12 dp while pressed
@Composable
private fun AddButton(onClick: () -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val elevation by animateDpAsState(
        if (pressed) 12.dp else 6.dp,
        tween(100, easing = FastOutLinearInEasing),
        label = "add button elevation",
    )
    Box(
        modifier
            .padding(32.dp)
            .size(56.dp)
            .shadow(elevation, CircleShape)
            .background(ADD_BUTTON_BACKGROUND, CircleShape)
            .floatingButtonBorder()
            .clickable(interactionSource = interactions, indication = LocalIndication.current, onClick = onClick)
            .testTag(ADD_FOLDER_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.fab_add),
            contentDescription = stringResource(R.string.action_add_folder),
            modifier = Modifier.size(24.dp),
        )
    }
}
