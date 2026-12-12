package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.playback.CarBrowseTree.Companion.ROOT_ID
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Test

class CarBrowseTreeTest {
    private val first = "content://t/tree/primary%3AFirst"
    private val second = "content://t/tree/primary%3ASecond"
    private val third = "content://t/tree/primary%3AThird"
    private var folders = listOf(first, second, third)
    private val lists = mapOf(
        first to listOf("$first/document/primary%3AFirst%2Fa.mp4", "$first/document/primary%3AFirst%2Fb.mkv"),
        second to listOf("$second/document/primary%3ASecond%2Fc.mp4"),
    )
    private val asked = mutableListOf<String>()
    private val tree = CarBrowseTree(
        { folders },
        { folder -> asked += folder; lists[folder].orEmpty() },
        { folder -> folder.substringAfterLast("%3A") },
    )

    private fun folder(url: String) = CarBrowseItem(url, url.substringAfterLast("%3A"), browsable = true)

    private fun file(url: String, title: String, mimeType: String? = null) = CarBrowseItem(url, title, browsable = false, mimeType)

    @Test
    @Covers(260)
    fun outsideCarModeTheRootListsFolders2AndOnThenTheFirstFoldersFilesInTheOrderGiven() {
        assertEquals(
            listOf(
                folder(second),
                folder(third),
                file(lists.getValue(first)[0], "a"),
                file(lists.getValue(first)[1], "b", "video/x-matroska"),
            ),
            tree.children(ROOT_ID, carMode = false),
        )
        assertEquals(listOf(first), asked)
    }

    @Test
    @Covers(260)
    fun inCarModeTheRootListsEveryFolderAndNoFile() {
        assertEquals(listOf(folder(first), folder(second), folder(third)), tree.children(ROOT_ID, carMode = true))
        assertEquals(emptyList<Any>(), asked)
    }

    @Test
    @Covers(260)
    fun aFolderListsItsFilesAndAnUnlistedOneOrAnUnknownIdNothing() {
        assertEquals(listOf(file(lists.getValue(second)[0], "c")), tree.children(second, carMode = true))
        assertEquals(emptyList<Any>(), tree.children(third, carMode = false))
        assertEquals(emptyList<Any>(), tree.children(lists.getValue(first)[0], carMode = false))
    }

    @Test
    @Covers(260)
    fun withNoFolderTheRootIsEmptyAndAnEmptyFolderIsLeftOut() {
        folders = emptyList()
        assertEquals(emptyList<Any>(), tree.children(ROOT_ID, carMode = false))
        folders = listOf("", second)
        assertEquals(listOf(folder(second)), tree.children(ROOT_ID, carMode = false))
        assertEquals(listOf(folder(second)), tree.children(ROOT_ID, carMode = true))
        assertEquals(emptyList<Any>(), asked)
        folders = listOf(second, "")
        assertEquals(listOf(file(lists.getValue(second)[0], "c")), tree.children(ROOT_ID, carMode = false))
        assertEquals(listOf(folder(second)), tree.children(ROOT_ID, carMode = true))
    }

    @Test
    @Covers(262)
    fun anIdWithMkvInItCarriesTheMatroskaMimeTypeAsK4s() {
        assertEquals("video/x-matroska", CarBrowseTree.mimeType("content://t/document/a.mkv"))
        assertEquals("video/x-matroska", CarBrowseTree.mimeType("content://t/document/a.mkv.m4"))
        assertEquals("video/x-matroska", CarBrowseTree.mimeType("content://t/tree/primary%3AShows.mkv"))
        assertEquals(null, CarBrowseTree.mimeType("content://t/document/a.mp4"))
        assertEquals(null, CarBrowseTree.mimeType("content://t/document/a.MKV"))
    }
}
