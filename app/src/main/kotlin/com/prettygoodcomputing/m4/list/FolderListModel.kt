package com.prettygoodcomputing.m4.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.Jav
import com.prettygoodcomputing.m4.core.library.ListRules
import com.prettygoodcomputing.m4.core.library.OppositeSelection
import com.prettygoodcomputing.m4.core.library.ResumeAction
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.player.VolumeKey
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FileLists
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.ListActions
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// a page's latest request to scroll its selection into view, the count-th; smooth for a remote's move
data class ScrollRequest(val count: Int, val smooth: Boolean)

/**
 * The list screen's state, as K4's MainActivity and its FileItemsFragment pages hold it: the folders, the one on
 * screen, each folder's shown list and highlighted file, the selected file per folder (K4's mSelectedItemMap, saved
 * with the folder on every change), selection mode's selected files (K4's action mode), the refresh spinner and the
 * folders already refreshed this session. A folder's list loads from FileLists' cache, or by a refresh when there is
 * none; each load runs the media scan after it. Move, Flag and Delete go through actions, which tests without them
 * may leave out. Call it on the main thread; refreshes and scans run on io.
 */
class FolderListModel(
    private val settings: FolderSettings,
    private val files: FileItemStore,
    private val lists: FileLists,
    private val scan: (folder: String) -> Boolean,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
    private val timers: Timers,
    private val actions: ListActions? = null,
    wallClock: () -> Long,
) {
    var folders by mutableStateOf(settings.selectedFolders())
        private set

    var folderIndex by mutableIntStateOf(0)
        private set

    // SwipeRefreshLayout.isRefreshing
    var refreshing by mutableStateOf(false)
        private set

    // bumped when records may have changed (a load, a scan, the player closing), so the rows read them again
    var recordChanges by mutableIntStateOf(0)
        private set

    // the adapter's mSelectedItems in selection mode, in the order they were picked, on the page on screen; empty outside
    // the mode, which ends whenever it empties, as MainActivity finishes its action mode
    var selection by mutableStateOf(emptyList<String>())
        private set

    val selecting: Boolean
        get() = selection.isNotEmpty()

    var onPlay: (url: String, files: List<String>) -> Unit = { _, _ -> }

    // MainActivity.onListFragmentFileListUpdated's prepareItem: the last played file, with the first folder's list
    var onPrepare: (url: String, files: List<String>) -> Unit = { _, _ -> }

    // MainActivity.cancelAutoPlay, as each of the list's actions K4 cancels auto play from calls it: a page selected or
    // its swipe ended, a refresh, the sort and portrait options, a tap or long press, Select All, Flag and Delete All
    // Finished
    var onAction: () -> Unit = {}

    // the list screen's own volume keys, while it is drawn
    internal var volumeKeyPresser: (VolumeKey) -> Unit = {}

    private val selectedItems = settings.lastSelectedItems().toMutableMap()

    // each page's own list and selection (FileItemsFragment.mFileList and mSelectedItem) and its adapter's highlight
    private val shown = mutableStateMapOf<String, List<String>>()
    private val pageSelections = mutableMapOf<String, String>()
    private val highlights = mutableStateMapOf<String, String>()
    private val scrollRequests = mutableStateMapOf<String, ScrollRequest>()

    // per page, the place of a selected file that left its list: the index of the row shown in its place (P5-D63, P5-D101)
    private val leftPlaces = mutableMapOf<String, MutableMap<String, Int>>()

    // per folder, its loads still running; when the last one ends, a pull's folder or one whose Refresh changed its list
    // selects its first file (row 415)
    private val loading = mutableMapOf<String, Int>()
    private val pulledFolders = mutableSetOf<String>()
    private val listsBeforeRefresh = mutableMapOf<String, List<String>>()
    private val refreshes = mutableMapOf<String, Mutex>()
    private val refreshedFolders = mutableSetOf<String>()
    private var dismissRefresh: Cancelable? = null
    private var pendingRefresh: Cancelable? = null
    private var resumed = false

    init {
        val lastSelectedFolder = settings.lastSelectedFolder()
        val lastPlayItem = settings.lastPlayItem()
        if (lastPlayItem.isNotEmpty() && lastPlayItem.startsWith(lastSelectedFolder)) {
            selectedItems[lastSelectedFolder] = lastPlayItem
        }
        folderIndex = ListRules.launchFolderIndex(folders, lastSelectedFolder, files.databaseLastUpdateTime(), wallClock())
    }

    val currentFolder: String
        get() = folders.getOrElse(folderIndex) { "" }

    fun fileList(folder: String): List<String> = shown[folder] ?: lists.cached(folder)

    fun highlight(folder: String): String = highlights[folder] ?: selectedItems[folder].orEmpty()

    fun scrollRequest(folder: String): ScrollRequest = scrollRequests[folder] ?: ScrollRequest(0, smooth = false)

    // read in composition, so a row redraws on recordChanges
    fun record(url: String): FileItem {
        recordChanges
        return files[url]
    }

    // MainActivity.getSelectedItem
    fun selectedItem(): String = selectedItems[currentFolder].orEmpty()

    // MainActivity.onPageSelected, which also ends selection mode
    fun selectFolder(index: Int) {
        onAction()
        endSelection()
        folderIndex = index
        saveLastSelected()
        refreshCurrentFolder()
    }

    // MainActivity.onResume: a rescan after over 1 hour away, one that M4 was closed for included, which leaves the auto
    // play of its opening on, else the folder's list as refreshFileItemsFragment shows it
    fun resume(now: Long) {
        val opening = !resumed
        resumed = true
        when (ListRules.onResume(folders.size, lists.lastPauseTime, now)) {
            ResumeAction.NONE -> Unit
            ResumeAction.REFRESH -> rescanWithSpinner(cancelsAutoPlay = !opening)
            ResumeAction.SHOW_SAVED_LIST -> refreshCurrentFolder()
        }
    }

    // MainActivity.onPageScrollStateChanged at SCROLL_STATE_IDLE: a swipe of the pages ended, on a new page or the same
    fun pageScrollEnded() = onAction()

    fun pause(now: Long) {
        lists.lastPauseTime = now
    }

    // MainActivity's Folders result: the folders saved and their pages rebuilt, on the same folder if it's still
    // selected, else the first
    fun setSelectedFolders(selected: List<String>) {
        val folder = currentFolder
        endSelection()
        settings.setSelectedFolders(selected)
        folders = selected
        folderIndex = maxOf(0, selected.indexOf(folder))
        saveLastSelected()
    }

    // the toolbar's Refresh: MainActivity.refresh(true), then the folder's first file selected when the rescan changes
    // its list (P8-D15)
    fun refresh() {
        val folder = currentFolder
        val before = shown[folder]
        if (folder.isNotEmpty() && before != null) {
            listsBeforeRefresh.getOrPut(folder) { before }
        }
        rescanWithSpinner()
    }

    // MainActivity.refresh(true): the spinner on and the folder rescanned, the selection kept; nothing with no folder, as
    // K4 has no page to refresh
    private fun rescanWithSpinner(cancelsAutoPlay: Boolean = true) {
        if (cancelsAutoPlay) onAction()
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        notifyDataSetChanged()
        refreshing = true
        load(folder, force = true)
    }

    // MainActivity.checkSortOptionsMenu: the folder on screen's sort order
    fun sortBy(): SortBy = settings.options(currentFolder).sort

    // MainActivity.sortBy: the folder on screen re-sorted by sort, its other options kept, then refresh(true); nothing
    // with no folder
    fun sortBy(sort: SortBy) {
        onAction()
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        lists.setOptions(folder, settings.options(folder).copy(sortBy = sort.prefValue))
        rescanWithSpinner()
    }

    // MainActivity.checkSortOptionsMenu: whether the folder on screen shows portrait files first
    fun portraitFirst(): Boolean = settings.options(currentFolder).showPortraitVideosFirst

    // MainActivity.togglePortraitVideosFirst: the folder on screen's portrait setting turned over, its other options
    // kept, then refresh(true); nothing with no folder
    fun togglePortraitFirst() {
        onAction()
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        val options = settings.options(folder)
        lists.setOptions(folder, options.copy(showPortraitVideosFirst = !options.showPortraitVideosFirst))
        rescanWithSpinner()
    }

    // MainActivity.checkSortOptionsMenu: the folder on screen's Audio Effects mode
    fun effectsMode(): EffectsMode = settings.options(currentFolder).effectsMode

    // MainActivity.setEffectsMode: the folder on screen's Audio Effects mode saved, its list and sort kept and nothing
    // rescanned, a playing file of that folder changing at once through the options listeners; nothing with no folder
    fun setEffectsMode(mode: EffectsMode) {
        onAction()
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        settings.setAudioEffectsMode(folder, mode)
    }

    // MainActivity.playLastItem, the play button and volume up: the selected file, or the first if it isn't listed,
    // with the page's list as the playlist; false when the list is empty
    fun playSelected(): Boolean {
        val list = fileList(currentFolder)
        val item = ListRules.itemToPlay(list.map(files::get), selectedItem()) ?: return false
        onPlay(item.url, list)
        return true
    }

    // MainActivity.onKeyDown's list branch, which the remote's volume keys call as the phone's do (P6-D20)
    fun pressVolumeKey(key: VolumeKey) = volumeKeyPresser(key)

    // MainActivity.selectAdjacentItemFromRemote's row: rows on from the selected file in direction (1 or -1), or the
    // first when it isn't listed, stopping at either end; none in selection mode or with an empty list
    fun remoteAdjacent(direction: Int, rows: Int): String? {
        val list = fileList(currentFolder)
        if (selecting || list.isEmpty()) return null
        return when (val index = list.indexOf(selectedItem())) {
            -1 -> list.first()
            else -> list[(index + direction * rows).coerceIn(0, list.size - 1)]
        }
    }

    // MainActivity.selectOppositeItemFromRemote's row: OppositeSelection over the page's list and its finished marks;
    // none in selection mode or with an empty list
    fun remoteOpposite(): String? {
        val list = fileList(currentFolder)
        if (selecting || list.isEmpty()) return null
        return list[OppositeSelection.getIndex(list.size, list.indexOf(selectedItem())) { files[list[it]].finished }]
    }

    // MainActivity.selectItemFromRemote's setSelectedItem and notifyDataSetChanged with mSmoothScrollToSelection: the
    // file selected and glided to the middle when off screen
    fun selectFromRemote(url: String) {
        setSelectedItem(url)
        notifyDataSetChanged(smooth = true)
    }

    // MainActivity's onPlay media button in the list: the selected file with the page's list, only while it's listed
    fun playListedSelection() {
        val list = fileList(currentFolder)
        val url = selectedItem()
        if (url in list) onPlay(url, list)
    }

    // MainActivity.onRefresh, the pull down: the selection cleared, selection mode's too, and the folder rescanned; its
    // first file is selected when the rescan ends (row 415)
    fun pullRefresh() {
        onAction()
        cancelPendingRefresh()
        endSelection()
        refreshing = true
        setSelectedItem("")
        notifyDataSetChanged()
        val folder = currentFolder
        if (folder.isNotEmpty()) {
            pulledFolders += folder
        }
        load(folder, force = true)
    }

    // the adapter's click and MainActivity.onListFragmentClick: the file highlighted, selected and played in the
    // page's list; in selection mode it is highlighted and toggled instead, and selected only while the mode lasts
    fun tap(folder: String, url: String) {
        onAction()
        folders.indexOf(folder).takeIf { it >= 0 && it != folderIndex }?.let(::selectFolder)
        highlights[folder] = url
        if (selecting) {
            selection = ListRules.toggleSelected(selection, url)
            if (selecting) setSelectedItem(url)
            return
        }
        setSelectedItem(url)
        onPlay(selectedItem(), fileList(folder))
    }

    // the adapter's long click and MainActivity.onListFragmentLongClick: the file highlighted and selected, and selection
    // mode started on it alone; in the mode, a long press on another file starts the selection again from it, as the
    // adapter's rows show
    fun longPress(folder: String, url: String) {
        onAction()
        folders.indexOf(folder).takeIf { it >= 0 && it != folderIndex }?.let(::selectFolder)
        if (!selecting || highlight(folder) != url) {
            selection = listOf(url)
        }
        highlights[folder] = url
        setSelectedItem(url)
    }

    // MainActivity.updateActionModeTitle: "selected / total, size" over the page on screen's list
    fun selectionTitle(): String =
        ListRules.selectionTitle(selection.map { record(it).fileSize }, fileList(currentFolder).size).orEmpty()

    // MainActivity.selectAll: every file of the page on screen selected, or the mode ended when as many already are
    fun selectAll() {
        onAction()
        selection = ListRules.selectAll(selection, fileList(currentFolder))
    }

    // MainActivity.onDestroyActionMode: the adapter's selection back to the highlighted file alone
    fun endSelection() {
        selection = emptyList()
    }

    // MainActivity.markFilesAsFinished: the mode ends, then after 100 ms the selected files are marked finished, or
    // unmarked when all already are (ListRules.toggleFinished), and the page redraws
    fun markSelectionFinished() {
        val selected = selection
        endSelection()
        timers.post(COROUTINE_INTERACTIVE_DELAY) {
            files.updateAll(selected, ListRules::toggleFinished)
            notifyDataSetChanged()
        }
    }

    // MainActivity.rotateFiles: the mode ends, then after 100 ms each selected file's rotated flag turns over and the page
    // redraws, in the same order
    fun rotateSelection() {
        val selected = selection
        endSelection()
        timers.post(COROUTINE_INTERACTIVE_DELAY) {
            files.updateAll(selected) { items -> items.map { it.copy(rotated = !it.rotated) } }
            notifyDataSetChanged()
        }
    }

    // onActionItemClicked's Move, Flag and Delete: the selected files leave the page, and the mode ends
    fun moveSelection() = actOnSelection { actions?.move(it) }

    fun flagSelection() = actOnSelection { actions?.flag(it) }

    fun deleteSelection() = actOnSelection { actions?.delete(it) }

    // MainActivity.flagAllFinished and deleteAllFinished: the folder on screen's finished files, from its cached list
    fun flagAllFinished() {
        onAction()
        act(finishedFiles()) { actions?.flag(it) }
    }

    // a folder whose files are of both types only while the finished ones count is rescanned 1 s after, emptied or not
    fun deleteAllFinished() {
        onAction()
        val listed = lists.cached(currentFolder).map { files[it] }
        val leavesOneType = Jav.hasBothFileTypes(listed, includeFinished = true) && !Jav.hasBothFileTypes(listed)
        act(finishedFiles(), rescanAfter = leavesOneType) { actions?.delete(it) }
    }

    private fun finishedFiles(): List<String> = lists.cached(currentFolder).filter { files[it].finished }

    private fun actOnSelection(action: suspend (List<String>) -> Unit) {
        val selected = selection
        act(selected, action = action)
        endSelection()
    }

    // MainActivity.moveFiles, flagFiles and deleteFiles: notifyItemsRemoved takes the files off the page on screen at
    // once, then the action runs and an emptied page, or every page with rescanAfter, is rescanned
    private fun act(urls: List<String>, rescanAfter: Boolean = false, action: suspend (List<String>) -> Unit) {
        val folder = currentFolder
        if (folder.isNotEmpty()) {
            val removed = urls.toHashSet()
            showList(folder, fileList(folder).filter { it !in removed })
            listsBeforeRefresh[folder]?.let { before -> listsBeforeRefresh[folder] = before.filter { it !in removed } }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            action(urls)
            if (rescanAfter) refreshWithDelay() else refreshIfEmpty()
        }
    }

    // MainActivity.refreshWithDelay: the page on screen loses its selection and is rescanned 1 s later without the spinner
    private fun refreshWithDelay() {
        setSelectedItem("")
        postRescan()
        recordChanges++
    }

    // MainActivity.refreshIfEmpty: the page on screen, once empty, loses its selection and is rescanned 1 s later
    // without the spinner (mRefreshAction's refresh()); the subtitle reads the records again either way
    private fun refreshIfEmpty() {
        if (fileList(currentFolder).isEmpty()) {
            setSelectedItem("")
            postRescan()
        }
        recordChanges++
    }

    private fun postRescan() {
        cancelPendingRefresh()
        pendingRefresh = timers.post(REFRESH_DELAY) {
            pendingRefresh = null
            rescan()
        }
    }

    private fun rescan() {
        onAction()
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        notifyDataSetChanged()
        load(folder, force = true)
    }

    private fun cancelPendingRefresh() {
        pendingRefresh?.cancel()
        pendingRefresh = null
    }

    // MainActivity.onPlayerFragmentFinish closing to the list: the file that played is selected and scrolled to
    fun playerClosed(url: String) {
        setSelectedItem(url)
        notifyDataSetChanged()
    }

    // MainActivity.refreshFileItemsFragment and its Impl: the spinner on a folder's first visit, then a load when its
    // list is empty and none runs
    private fun refreshCurrentFolder() {
        val folder = currentFolder
        if (folder.isEmpty()) {
            return
        }
        if (refreshedFolders.add(folder)) {
            refreshing = true
        }
        if (folder !in loading && fileList(folder).isEmpty()) {
            refreshing = true
            load(folder, force = false)
        } else {
            refreshing = false
        }
    }

    // FileItemsFragment.refresh: the cached list, or a rescan
    private fun load(folder: String, force: Boolean) {
        val cached = lists.cached(folder)
        if (!force && cached.isNotEmpty()) {
            setFileList(folder, cached, touchSelection = true)
            return
        }
        loading[folder] = loading.getOrElse(folder) { 0 } + 1
        scope.launch {
            try {
                val list = refreshes.getOrPut(folder) { Mutex() }.withLock { withContext(io) { lists.refresh(folder) } }
                setFileList(folder, list, touchSelection = false)
                if (loading[folder] == 1) {
                    selectFirstFileAfterRescan(folder, list)
                }
            } finally {
                val left = loading.getValue(folder) - 1
                if (left > 0) {
                    loading[folder] = left
                } else {
                    loading -= folder
                    pulledFolders -= folder
                    listsBeforeRefresh -= folder
                }
            }
        }
    }

    // the last rescan of a pulled folder, or of a Refreshed one whose list changed, selects and saves its first file and
    // scrolls to it, on screen or not (P8-D05, P8-D15); an empty list selects nothing
    private fun selectFirstFileAfterRescan(folder: String, list: List<String>) {
        val before = listsBeforeRefresh[folder]
        val first = list.firstOrNull() ?: return
        if (folder in pulledFolders || (before != null && before != list)) {
            selectedItems[folder] = first
            saveLastSelected()
            selectInPage(folder, first)
            recordChanges++
        }
    }

    // FileItemsFragment.setFileList: a new adapter on the page's selection, which ends selection mode on the page on
    // screen, then the media scan
    private fun setFileList(folder: String, list: List<String>, touchSelection: Boolean) {
        if (folder == currentFolder) {
            endSelection()
        }
        showList(folder, list)
        highlights[folder] = pageSelections[folder] ?: selectedItems[folder].orEmpty()
        if (touchSelection) {
            selectInPage(folder, pageSelections[folder] ?: selectedItems[folder].orEmpty())
        }
        fileListUpdated(folder, list)
        scope.launch {
            if (withContext(io) { scan(folder) }) {
                recordChanges++
            }
        }
    }

    // MainActivity.onListFragmentFileListUpdated: the spinner goes 750 ms on, the first one posted winning as in K4,
    // and the first folder's list, when it holds the last played file, is prepared with it
    private fun fileListUpdated(folder: String, list: List<String>) {
        notifyDataSetChanged()
        if (dismissRefresh == null) {
            dismissRefresh = timers.post(DISMISS_REFRESH_DELAY) {
                dismissRefresh = null
                refreshing = false
            }
        }
        if (folder == folders.firstOrNull()) {
            val url = settings.lastPlayItem()
            if (url in list) onPrepare(url, list)
        }
    }

    // MainActivity.notifyDataSetChangedImpl: the page on screen selects the selected file again and redraws
    fun notifyDataSetChanged(smooth: Boolean = false) {
        val folder = currentFolder
        if (folder.isNotEmpty()) {
            selectInPage(folder, selectedItem(), smooth)
        }
        recordChanges++
    }

    // a selected file the new list leaves out keeps its place: the first row shown after it that the new list still
    // holds, wherever the new list shows it
    private fun showList(folder: String, list: List<String>) {
        val before = fileList(folder)
        val kept = list.toHashSet()
        val selected = setOfNotNull(pageSelections[folder], selectedItems[folder]) - ""
        val places = leftPlaces.getOrPut(folder) { mutableMapOf() }
        places.keys.retainAll(selected - kept)
        (selected - kept).forEach { url ->
            val after = before.indexOf(url).takeIf { it >= 0 }?.plus(1) ?: places[url] ?: return@forEach
            places[url] = before.drop(after).firstOrNull { it in kept }?.let(list::indexOf) ?: list.size
        }
        shown[folder] = list
    }

    // FileItemsFragment.setSelectedItem: a file no longer listed falls to the row shown in its place, or to the closest
    // one in the sort's order when the page never showed it; the selection scrolls into view
    private fun selectInPage(folder: String, url: String, smooth: Boolean = false) {
        pageSelections[folder] = url
        if (url.isEmpty()) {
            return
        }
        val list = fileList(folder)
        val place = leftPlaces[folder]?.get(url)
        val selection = when {
            url in list -> url
            place == null -> lists.findClosest(folder, list, url)
            else -> FileSorter.rowInPlace(list, place).orEmpty()
        }
        pageSelections[folder] = selection
        highlights[folder] = selection
        if (selection in list) {
            scrollRequests[folder] = ScrollRequest(scrollRequest(folder).count + 1, smooth)
        }
    }

    // MainActivity.setSelectedItem and saveLastSelected
    private fun setSelectedItem(url: String) {
        val folder = currentFolder
        if (folder.isNotEmpty()) {
            selectedItems[folder] = url
        }
        saveLastSelected()
    }

    private fun saveLastSelected() {
        settings.setLastSelectedFolder(currentFolder)
        settings.setLastSelectedItems(selectedItems)
    }

    companion object {
        const val DISMISS_REFRESH_DELAY = 750L
        const val COROUTINE_INTERACTIVE_DELAY = 100L
        const val REFRESH_DELAY = 1_000L
    }
}
