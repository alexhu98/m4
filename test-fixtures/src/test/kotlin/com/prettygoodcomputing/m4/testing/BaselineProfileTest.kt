package com.prettygoodcomputing.m4.testing

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The baseline profile the release build ships, as :app:generateReleaseBaselineProfile wrote it. */
class BaselineProfileTest {

    private val rules = File(
        requireNotNull(System.getProperty("m4.baselineProfile")) { "m4.baselineProfile is unset; run through Gradle" },
    ).readLines()

    @Test
    @Covers(416)
    fun coversTheColdStartToTheListAndScrollingIt() {
        val startup = listOf(
            "com/prettygoodcomputing/m4/M4Application;->onCreate(",
            "com/prettygoodcomputing/m4/MainActivity;->onCreate(",
            "com/prettygoodcomputing/m4/list/ListScreenKt;->ListScreen(",
            "com/prettygoodcomputing/m4/list/ListScreenKt;->FolderPage(",
            "com/prettygoodcomputing/m4/list/ListScreenKt;->FileRow-",
            "androidx/compose/foundation/pager/PagerMeasureKt;->measurePager-",
            "androidx/compose/foundation/lazy/LazyListMeasureKt;->measureLazyList-",
        )
        val afterStartup = listOf(
            "androidx/compose/foundation/lazy/LazyListState;->onScroll\$",
            "androidx/compose/foundation/gestures/DefaultFlingBehavior;->performFling(",
            "com/prettygoodcomputing/m4/list/FolderSwipe;->performFling(",
            "com/prettygoodcomputing/m4/list/FolderListModel;->selectFolder(",
        )
        val missing = startup.filterNot { hasMethod(it, "HS") } + afterStartup.filterNot { hasMethod(it, "HP") }
        assertEquals(emptyList<String>(), missing)
    }

    private fun hasMethod(method: String, flags: String): Boolean = rules.any { rule ->
        flags.all { it in rule.substringBefore('L') } && rule.substringAfter('L').startsWith(method)
    }
}
