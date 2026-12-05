package com.prettygoodcomputing.m4.list

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.prettygoodcomputing.m4.R
import com.prettygoodcomputing.m4.SelectionToolbar
import com.prettygoodcomputing.m4.ToolbarIconButton

const val SELECT_ALL_TAG = "select-all"
const val MOVE_TAG = "move"
const val MARK_AS_FINISHED_TAG = "mark-as-finished"
const val FLAG_TAG = "flag"
const val ROTATE_TAG = "rotate"
const val DELETE_SELECTED_TAG = "delete-selected"

/**
 * MainActivity's action mode in selection mode (menu_fileitems.xml): "selected / total, size" as its title, then
 * Select All, Move, Mark as Finished, Flag, Rotate and Delete in K4's order. Every action but Select All ends the mode,
 * as onActionItemClicked finishes it; Move, Flag, Rotate and Delete reach their files with rows 64, 65, 67 and 68.
 */
@Composable
internal fun ListSelectionToolbar(model: FolderListModel) {
    SelectionToolbar(model.selectionTitle(), onDone = model::endSelection) {
        ToolbarIconButton(painterResource(R.drawable.ic_menu_select_all), stringResource(R.string.action_select_all), SELECT_ALL_TAG, model::selectAll)
        ToolbarIconButton(painterResource(R.drawable.ic_menu_move), stringResource(R.string.action_move), MOVE_TAG, model::endSelection)
        ToolbarIconButton(
            painterResource(R.drawable.ic_menu_mark_as_finished),
            stringResource(R.string.action_mark_as_finished),
            MARK_AS_FINISHED_TAG,
            model::markSelectionFinished,
        )
        ToolbarIconButton(painterResource(R.drawable.ic_menu_flag), stringResource(R.string.action_flag), FLAG_TAG, model::endSelection)
        ToolbarIconButton(painterResource(R.drawable.ic_menu_rotate), stringResource(R.string.action_rotate), ROTATE_TAG, model::endSelection)
        ToolbarIconButton(painterResource(R.drawable.ic_menu_delete), stringResource(R.string.action_delete), DELETE_SELECTED_TAG, model::endSelection)
    }
}
