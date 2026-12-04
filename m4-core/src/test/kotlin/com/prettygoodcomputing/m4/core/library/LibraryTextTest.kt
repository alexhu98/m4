package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Library
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class LibraryTextTest {

    private val recording = K4Library.load()
    private val savedLocale = Locale.getDefault()

    @Before
    fun useTheRecordingsLocale() {
        Locale.setDefault(Locale.forLanguageTag(recording.environment.locale))
    }

    @After
    fun restoreLocale() {
        Locale.setDefault(savedLocale)
    }

    @Test
    @Covers(8)
    fun progressIconMatchesK4() {
        val wrong = recording.progressIcons.mapNotNull { case ->
            val icon = LibraryText.progressIcon(FileItem("probe://progress", position = case.position, duration = case.duration, finished = case.finished))
            if (icon.drawableName == case.icon) null else "${case.position}/${case.duration} finished ${case.finished}: ${icon.drawableName}, K4 ${case.icon}"
        }
        assertEquals(emptyList<String>(), wrong)
        check(recording.progressIcons.isNotEmpty())
    }

    @Test
    fun timeTextMatchesK4() {
        val wrong = recording.times.mapNotNull { case ->
            val text = LibraryText.formatTime(case.time, case.showZero, case.suffix)
            if (text == case.text) null else "${case.time} ${case.showZero} '${case.suffix}': '$text', K4 '${case.text}'"
        }
        assertEquals(emptyList<String>(), wrong)
        check(recording.times.isNotEmpty())
    }

    @Test
    fun sizeTextMatchesK4() {
        val files = recording.fileSizes.filter { LibraryText.formatFileSize(it.size) != it.text }
        val folders = recording.folderSizes.filter { LibraryText.formatFolderSize(it.size) != it.text }
        assertEquals(emptyList<K4Library.SizeCase>(), files + folders)
        check(recording.fileSizes.isNotEmpty() && recording.folderSizes.isNotEmpty())
    }

    @Test
    fun fileNameMatchesK4() {
        assertEquals(emptyList<K4Library.FileNameCase>(), recording.fileNames.filter { LibraryText.formatFileName(it.url) != it.text })
        check(recording.fileNames.isNotEmpty())
    }

    @Test
    fun folderNameIsTheFolderOnThePhoneOrANamedVolume() {
        val noName = { _: String, _: String -> "" }
        val tree = "content://com.android.externalstorage.documents/tree/"
        assertEquals("Movies", LibraryText.formatFolderName("${tree}primary%3AMovies", noName))
        assertEquals("new", LibraryText.formatFolderName("${tree}primary%3AMovies%2Fnew", noName))
        assertEquals("Movies", LibraryText.formatFolderName("${tree}1A2B-3C4D%3AMovies", { _, uuid -> if (uuid == "1A2B-3C4D") "USB drive" else "" }))
        assertEquals("1A2B-3C4D:Movies", LibraryText.formatFolderName("${tree}1A2B-3C4D%3AMovies", noName))
        assertEquals("abcd1234://Movies", LibraryText.formatFolderName("${tree}abcd1234-0000-1111-2222-333344445555%3AMovies", noName))
        assertEquals("Movies", LibraryText.formatFolderName("http://192.0.2.1:8080/-/Movies", noName))
    }
}
