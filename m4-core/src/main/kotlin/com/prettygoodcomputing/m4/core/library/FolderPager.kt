package com.prettygoodcomputing.m4.core.library

import kotlin.math.max

// the folder pages repeat in laps so a swipe past either end follows the finger into the folder on the other end (K4's FolderPager)
object FolderPager {
    const val PAGE_BUDGET = 10000

    fun getPageCount(folderCount: Int): Int = folderCount * getLaps(folderCount)

    fun getStartPage(folderCount: Int): Int = getLaps(folderCount) / 2 * folderCount

    fun toFolderIndex(page: Int, folderCount: Int): Int = if (folderCount > 0) page % folderCount else 0

    fun getPageInSameLap(page: Int, folderIndex: Int, folderCount: Int): Int = page - toFolderIndex(page, folderCount) + folderIndex

    private fun getLaps(folderCount: Int): Int = if (folderCount > 1) max(1, PAGE_BUDGET / folderCount) else 1
}
