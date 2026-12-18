package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Test

class ListRulesTest {

    private val folders = listOf("folder-a", "folder-b", "folder-c")
    private val saved = 1_700_000_000_000L
    private val files = listOf(FileItem("u/a.mp4"), FileItem("u/b.mp4"), FileItem("u/c.mp4"))

    @Test
    @Covers(3)
    fun launchReopensTheLastFolderOnlyWithinFiveMinutesOfTheLastSave() {
        assertEquals(2, ListRules.launchFolderIndex(folders, "folder-c", saved, saved + 5 * 60 * 1000L - 1))
        assertEquals(0, ListRules.launchFolderIndex(folders, "folder-c", saved, saved + 5 * 60 * 1000L))
        assertEquals(0, ListRules.launchFolderIndex(folders, "folder-gone", saved, saved + 1000L))
        assertEquals(0, ListRules.launchFolderIndex(emptyList(), "folder-c", saved, saved + 1000L))
        assertEquals(0, ListRules.launchFolderIndex(folders, "", 0L, saved))
    }

    @Test
    @Covers(21)
    fun comingBackAfterOverAnHourRescans() {
        val paused = 5_000_000L
        assertEquals(ResumeAction.REFRESH, ListRules.onResume(3, paused, paused + 60 * 60 * 1000L + 1))
        assertEquals(ResumeAction.SHOW_SAVED_LIST, ListRules.onResume(3, paused, paused + 60 * 60 * 1000L))
        assertEquals(ResumeAction.SHOW_SAVED_LIST, ListRules.onResume(3, 0L, paused + 2 * 60 * 60 * 1000L))
        assertEquals(ResumeAction.NONE, ListRules.onResume(0, paused, paused + 2 * 60 * 60 * 1000L))
    }

    @Test
    @Covers(286)
    fun volumeUpInTheListPlaysTheSelectedFileOrRaisesTheVolumeWhenTheListIsEmpty() {
        assertEquals(ListVolumeUp.Play(files[1]), ListRules.volumeUp(files, "u/b.mp4"))
        assertEquals(ListVolumeUp.Play(files[0]), ListRules.volumeUp(files, "u/gone.mp4"))
        assertEquals(ListVolumeUp.Play(files[0]), ListRules.volumeUp(files, ""))
        assertEquals(ListVolumeUp.RaiseVolume, ListRules.volumeUp(emptyList(), "u/b.mp4"))
    }

    @Test
    @Covers(66)
    fun markingFinishesAllUnlessAllAreFinishedAlready() {
        val mixed = listOf(FileItem("u/a.mp4", finished = true), FileItem("u/b.mp4"))
        assertEquals(listOf(true, true), ListRules.toggleFinished(mixed).map { it.finished })
        val done = listOf(FileItem("u/a.mp4", finished = true), FileItem("u/b.mp4", finished = true))
        assertEquals(listOf(false, false), ListRules.toggleFinished(done).map { it.finished })
        assertEquals(emptyList<FileItem>(), ListRules.toggleFinished(emptyList()))
    }

    @Test
    @Covers(66)
    fun aFileWithinFiveMinutesOfItsEndGoesBackToTheStartEitherWay() {
        val minute = 60_000L
        val nearEnd = FileItem("u/a.mp4", position = 56 * minute, duration = 60 * minute)
        val atFiveMinutes = FileItem("u/b.mp4", position = 55 * minute, duration = 60 * minute)
        val unknownLength = FileItem("u/c.mp4", position = 10 * minute)
        assertEquals(listOf(1L, 55 * minute, 10 * minute), ListRules.toggleFinished(listOf(nearEnd, atFiveMinutes, unknownLength)).map { it.position })
        val unmarked = ListRules.toggleFinished(listOf(nearEnd.copy(finished = true)))
        assertEquals(listOf(1L to false), unmarked.map { it.position to it.finished })
    }

    @Test
    @Covers(61)
    fun theSelectionTitleCountsTheSelectedAndTotalsTheirSizeInGigabytes() {
        val gib = 1024L * 1024L * 1024L
        assertEquals("1 / 12, 0.5G", ListRules.selectionTitle(listOf(gib / 2), 12))
        assertEquals("3 / 3, 2.3G", ListRules.selectionTitle(listOf(gib, gib, gib / 4), 3))
        assertEquals("1 / 4, 0.0G", ListRules.selectionTitle(listOf(0L), 4))
        assertEquals(null, ListRules.selectionTitle(emptyList(), 4))
    }

    @Test
    @Covers(60, 62)
    fun aTapInSelectionModeTogglesTheFileAndUnselectingTheLastLeavesNone() {
        val one = ListRules.toggleSelected(listOf("u/a.mp4"), "u/c.mp4")
        assertEquals(listOf("u/a.mp4", "u/c.mp4"), one)
        assertEquals(listOf("u/c.mp4"), ListRules.toggleSelected(one, "u/a.mp4"))
        assertEquals(emptyList<String>(), ListRules.toggleSelected(listOf("u/c.mp4"), "u/c.mp4"))
    }

    @Test
    @Covers(63)
    fun selectAllSelectsEveryFileUnlessAsManyAreSelectedAlready() {
        val listed = listOf("u/a.mp4", "u/b.mp4", "u/c.mp4")
        assertEquals(listed, ListRules.selectAll(listOf("u/b.mp4"), listed))
        assertEquals(emptyList<String>(), ListRules.selectAll(listOf("u/c.mp4", "u/a.mp4", "u/b.mp4"), listed))
        assertEquals(emptyList<String>(), ListRules.selectAll(emptyList(), emptyList()))
    }

    @Test
    fun aSelectionOffScreenScrollsAsK4sRecyclerViewDoes() {
        // rows 10 to 16 wholly on screen in a list of 40: 7 on screen
        assertEquals(null, ListRules.scrollToSelection(12, 10, 16, 40))
        assertEquals(null, ListRules.scrollToSelection(-1, 10, 16, 40))
        assertEquals(null, ListRules.scrollToSelection(30, -1, -1, 40))
        assertEquals(ListScroll(30 + 7 / 2 + 1, atBottom = true), ListRules.scrollToSelection(30, 10, 16, 40))
        assertEquals(ListScroll(39, atBottom = true), ListRules.scrollToSelection(38, 10, 16, 40))
        assertEquals(ListScroll(5 - (7 / 2 - 1), atBottom = false), ListRules.scrollToSelection(5, 10, 16, 40))
        assertEquals(ListScroll(0, atBottom = false), ListRules.scrollToSelection(1, 10, 16, 40))
    }

    @Test
    fun aSmoothScrollBringsTheRowToTheMiddle() {
        // rows 100 px tall in a view 700 px tall, row 10 wholly on screen with its top at 20 px
        assertEquals(20 + 20 * 100 - 300, ListRules.scrollToCenter(20, 10, 30, 100, 700))
        assertEquals(20 - 5 * 100 - 300, ListRules.scrollToCenter(20, 10, 5, 100, 700))
        assertEquals("a row already in the middle stays", 0, ListRules.scrollToCenter(300, 10, 10, 100, 700))
    }

    @Test
    fun aSmoothScrollLasts250msAnd1msPer4DpUpTo600ms() {
        assertEquals(250, ListRules.smoothScrollMillis(0f))
        assertEquals(250, ListRules.smoothScrollMillis(3.9f))
        assertEquals(350, ListRules.smoothScrollMillis(400f))
        assertEquals(599, ListRules.smoothScrollMillis(1_399f))
        assertEquals(600, ListRules.smoothScrollMillis(1_400f))
        assertEquals(600, ListRules.smoothScrollMillis(10_000f))
    }
}
