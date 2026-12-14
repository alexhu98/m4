package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cases worked from K4's DataStore.isJav, hasPrefix and hasBothFileTypes (DataStore.kt:299-315, 865-869). Names are synthetic. */
class JavTest {

    private fun item(name: String, finished: Boolean = false, deleted: Boolean = false, error: Boolean = false) =
        FileItem("content://probe/tree/x/document/x%2F${name.replace(" ", "%20")}", finished = finished, deleted = deleted, error = error)

    @Test
    @Covers(56)
    fun namesWithTheThreeMarksOrTheTwoLetterShapeAreJav() {
        val jav = listOf(
            "clip JAPANHDV one.mp4",
            "S-CUTE 12.mp4",
            "my CARIB clip.mp4",
            "AB CDE-123.mp4",
            "AB CDE-123",
            "AB 1CDE-2.mp4",
            "AB C1-9.mp4",
        )
        val others = listOf(
            "clip japanhdv one.mp4",
            "Carib.mp4",
            "ab CDE-123.mp4",
            "ABC DEF-123.mp4",
            "AB C-123.mp4",
            "AB CDE-x.mp4",
            "AB CDE123.mp4",
            " AB CDE-123.mp4",
            "AB-CDE-123.mp4",
            "xAB CDE-123.mp4",
        )
        assertEquals(jav, jav.filter { Jav.isJav(it) })
        assertEquals(emptyList<String>(), others.filter { Jav.isJav(it) })
    }

    @Test
    fun aPrefixIsTwoCapitalsAndASpaceAtTheStart() {
        assertEquals(
            listOf(true, true, true, false, false, false, false),
            listOf("AB anything.mp4", "AB CDE-123.mp4", "AB ", "Ab x.mp4", "AB", "ABC x.mp4", " AB x.mp4").map { Jav.hasPrefix(it) },
        )
    }

    @Test
    fun bothTypesCountOnlyFilesNeitherDeletedNorFailedAndFinishedOnesOnlyWhenAsked() {
        val jav = item("AB CDE-1.mp4")
        val other = item("clip a.mp4")
        assertTrue(Jav.hasBothFileTypes(listOf(jav, other)))
        assertFalse(Jav.hasBothFileTypes(listOf(jav, item("AB CDE-2.mp4"))))
        assertFalse(Jav.hasBothFileTypes(listOf(other, item("clip b.mp4"))))
        assertFalse(Jav.hasBothFileTypes(emptyList()))

        val finishedJav = item("AB CDE-1.mp4", finished = true)
        assertFalse(Jav.hasBothFileTypes(listOf(finishedJav, other)))
        assertTrue(Jav.hasBothFileTypes(listOf(finishedJav, other), includeFinished = true))
        assertFalse(Jav.hasBothFileTypes(listOf(item("AB CDE-1.mp4", deleted = true), other), includeFinished = true))
        assertFalse(Jav.hasBothFileTypes(listOf(jav, item("clip a.mp4", error = true)), includeFinished = true))
    }
}
