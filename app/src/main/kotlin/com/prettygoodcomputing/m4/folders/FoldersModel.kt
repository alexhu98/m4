package com.prettygoodcomputing.m4.folders

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * The Folders screen's state, as K4's SelectedFoldersActivity holds it: the folders being chosen, the one tapped (its
 * action mode is on while there is one), and the server's folders, asked for once as the screen opens. [changed] is
 * K4's RESULT_OK: set by every add, removal, move and discover, but not by a folder picked again, each of which calls
 * [onChange]. Kept across a turn of the phone and, once changed, across Android stopping M4 in the background (in
 * [saved]), which K4 loses.
 */
class FoldersModel(
    selectedFolders: List<String>,
    private val saved: SavedStateHandle = SavedStateHandle(),
    streamingFolders: suspend () -> List<String>,
) : ViewModel() {
    val folders = mutableStateListOf<String>().apply {
        addAll(saved.get<Array<String>>(SAVED_FOLDERS)?.asList() ?: selectedFolders)
    }

    var selectedItem by mutableStateOf("")
        private set

    var streamingFolders by mutableStateOf(emptyList<String>())
        private set

    var changed = saved.contains(SAVED_FOLDERS)
        private set

    // called after each change, with the folders as they now are
    var onChange: () -> Unit = {}

    val selecting: Boolean
        get() = selectedItem.isNotEmpty()

    init {
        viewModelScope.launch { this@FoldersModel.streamingFolders = streamingFolders() }
    }

    // the picker's folder, unless it's already listed
    fun add(folder: String) {
        if (folder !in folders) {
            folders += folder
            changed()
        }
    }

    // discoverStreamingFolders: the server's folders not yet listed go at the end
    fun discover() {
        streamingFolders.forEach { if (it !in folders) folders += it }
        changed()
    }

    // onListFragmentClick: true when the folder was already selected, which ends the selection and so the screen
    fun tap(folder: String): Boolean {
        if (folder == selectedItem) return true
        selectedItem = folder
        return false
    }

    // onActionItemClicked's Delete: true when the selected folder went, which closes the screen
    fun delete(): Boolean {
        val index = folders.indexOf(selectedItem)
        if (index < 0) return false
        folders.removeAt(index)
        changed()
        return true
    }

    // onListFragmentDeleted, a swipe
    fun remove(folder: String) {
        folders.remove(folder)
        changed()
    }

    // onListFragmentMove: the two folders swap places
    fun swap(from: Int, to: Int) {
        val folder = folders[from]
        folders[from] = folders[to]
        folders[to] = folder
        changed()
    }

    private fun changed() {
        changed = true
        saved[SAVED_FOLDERS] = folders.toTypedArray()
        onChange()
    }

    private companion object {
        const val SAVED_FOLDERS = "folders"
    }
}
