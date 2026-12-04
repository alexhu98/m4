package com.prettygoodcomputing.m4.folders

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.M4Theme

/**
 * K4's SelectedFoldersActivity: the selected folders to add to, discover, reorder and remove. Its result is K4's:
 * RESULT_OK with the folders in [EXTRA_SELECTED_FOLDERS] once anything changed, else RESULT_CANCELED.
 */
class FoldersActivity : ComponentActivity() {
    internal val model by viewModels<FoldersModel> {
        viewModelFactory {
            initializer {
                FoldersModel(
                    M4Application.folderSettings.selectedFolders(),
                    createSavedStateHandle(),
                    M4Application.streamingMedia::folders,
                )
            }
        }
    }

    // the picked folder keeps its read and write access, picked again or not, as in K4
    private val openDocumentTree = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val tree = result.data?.data
        if (result.resultCode == RESULT_OK && tree != null) {
            M4Application.log.v(TAG, "picked $tree")
            model.add(tree.toString())
            contentResolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        model.onChange = ::setFoldersResult
        if (model.changed) setFoldersResult()
        setContent {
            M4Theme {
                FoldersScreen(model, M4Application::folderName, onAdd = ::pickFolder, onClose = ::finish)
            }
        }
    }

    private fun pickFolder() = openDocumentTree.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))

    // setActivityResult, on every change as in K4, and again after a turn of the phone
    private fun setFoldersResult() {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SELECTED_FOLDERS, model.folders.toTypedArray()))
    }

    override fun onDestroy() {
        model.onChange = {}
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SELECTED_FOLDERS = "selected-folders"
        private const val TAG = "M4FoldersActivity"

        fun newIntent(context: Context): Intent = Intent(context, FoldersActivity::class.java)
    }
}
