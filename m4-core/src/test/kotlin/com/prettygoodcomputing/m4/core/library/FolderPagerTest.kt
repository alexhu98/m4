package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Covers(2)
class FolderPagerTest {

    @Test
    fun noFoldersHasNoPages() {
        assertEquals(0, FolderPager.getPageCount(0))
        assertEquals(0, FolderPager.getStartPage(0))
        assertEquals(0, FolderPager.toFolderIndex(0, 0))
    }

    @Test
    fun oneFolderDoesNotLoop() {
        assertEquals(1, FolderPager.getPageCount(1))
        assertEquals(0, FolderPager.getStartPage(1))
        assertEquals(0, FolderPager.getPageInSameLap(0, 0, 1))
    }

    @Test
    fun severalFoldersLoopInWholeLapsWithinTheBudget() {
        for (folderCount in listOf(2, 3, 7, 101)) {
            val pageCount = FolderPager.getPageCount(folderCount)
            assertEquals(0, pageCount % folderCount)
            assertTrue(pageCount <= FolderPager.PAGE_BUDGET)
            assertTrue(pageCount > FolderPager.PAGE_BUDGET - folderCount)
        }
    }

    @Test
    fun startPageIsTheFirstFolderInTheMiddleLap() {
        for (folderCount in listOf(2, 3, 7)) {
            val startPage = FolderPager.getStartPage(folderCount)
            assertEquals(0, FolderPager.toFolderIndex(startPage, folderCount))
            val pageCount = FolderPager.getPageCount(folderCount)
            assertTrue(startPage >= pageCount / 2 - folderCount)
            assertTrue(startPage <= pageCount / 2)
        }
    }

    @Test
    fun swipingPastEitherEndOfALapReachesTheFolderOnTheOtherEnd() {
        val folderCount = 3
        val startPage = FolderPager.getStartPage(folderCount)
        assertEquals(2, FolderPager.toFolderIndex(startPage - 1, folderCount))
        assertEquals(1, FolderPager.toFolderIndex(startPage + 1, folderCount))
        assertEquals(0, FolderPager.toFolderIndex(startPage + 3, folderCount))
    }

    @Test
    fun pageInSameLapKeepsTheLap() {
        val folderCount = 7
        val page = FolderPager.getStartPage(folderCount) + 2 * folderCount + 5
        assertEquals(page - 5, FolderPager.getPageInSameLap(page, 0, folderCount))
        assertEquals(page - 2, FolderPager.getPageInSameLap(page, 3, folderCount))
        assertEquals(page, FolderPager.getPageInSameLap(page, 5, folderCount))
    }

    @Test
    fun pagesMatchK4sRecording() {
        val cases = K4Library.load().pager
        val wrong = cases.flatMap { case ->
            val count = case.folderCount
            val counts = listOf(FolderPager.getPageCount(count) to case.pageCount, FolderPager.getStartPage(count) to case.startPage)
                .filter { (m4, k4) -> m4 != k4 }.map { "$count folders: page count or start ${it.first}, K4 ${it.second}" }
            counts + case.samples.mapNotNull { sample ->
                val index = FolderPager.toFolderIndex(sample.page, count)
                val sameLap = if (count > 0) FolderPager.getPageInSameLap(sample.page, (index + 1) % count, count) else null
                if (index == sample.folderIndex && sameLap == sample.pageInSameLap) null
                else "$count folders, page ${sample.page}: $index $sameLap, K4 ${sample.folderIndex} ${sample.pageInSameLap}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        check(cases.isNotEmpty())
    }
}
