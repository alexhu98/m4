package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.core.store.SelectedFolderOptions
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Library
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FileSorterTest {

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

    private fun url(folder: String, name: String) =
        "content://com.android.externalstorage.documents/tree/primary%3AProbe%2F$folder/document/primary%3AProbe%2F$folder%2F${name.replace(" ", "%20")}"

    private fun item(folder: String, file: K4Library.SortFile) = FileItem(
        url = url(folder, file.name),
        fileSize = file.fileSize,
        duration = file.duration,
        lastModified = file.lastModified,
        rotated = file.rotated,
        finished = file.finished,
    )

    private fun checkSorts(sortBy: String) {
        val cases = recording.sorts.filter { it.sortBy == sortBy }
        val sorter = FileSorter()
        val wrong = cases.flatMap { case ->
            val folder = "sort-${case.name}".replace(" ", "-")
            case.steps.mapIndexedNotNull { index, step ->
                val items = step.files.map { item(folder, it) }
                val sorted = sorter.sort(items, SortBy.fromPrefValue(sortBy)).map { it.name }
                val compared = when (items.size > 1) {
                    true -> items.sortedWith(sorter.comparator(items, SortBy.fromPrefValue(sortBy), FileSorter.hasRotatedVideo(items))).map { it.name }
                    false -> items.map { it.name }
                }
                if (sorted == step.sorted && compared == step.compared) null
                else "${case.name} step ${index + 1}: shown $sorted, K4 ${step.sorted}; compared $compared, K4 ${step.compared}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        check(cases.isNotEmpty())
    }

    @Test
    @Covers(51)
    fun byNameMatchesK4() = checkSorts(K4Library.SORT_BY_NAME)

    @Test
    @Covers(52)
    fun byDateMatchesK4() = checkSorts(K4Library.SORT_BY_DATE)

    @Test
    @Covers(53)
    fun bySizeMatchesK4() = checkSorts(K4Library.SORT_BY_SIZE)

    @Test
    @Covers(54)
    fun byDurationMatchesK4() = checkSorts(K4Library.SORT_BY_DURATION)

    @Test
    fun scoresKeptForOneFolderAreDroppedWhenAnotherFolderBringsANewFile() {
        val sorter = FileSorter()
        val mb = 1024L * 1024L
        val first = listOf(FileItem(url("a", "big.mp4"), fileSize = 900 * mb), FileItem(url("a", "small.mp4"), fileSize = 100 * mb))
        assertEquals(listOf("small.mp4", "big.mp4"), sorter.sort(first, SortBy.SIZE).map { it.name })
        val grown = listOf(first[0], first[1].copy(fileSize = 2000 * mb))
        assertEquals(listOf("small.mp4", "big.mp4"), sorter.sort(grown, SortBy.SIZE).map { it.name })
        sorter.sort(listOf(FileItem(url("b", "x.mp4")), FileItem(url("b", "y.mp4"))), SortBy.NAME)
        assertEquals(listOf("big.mp4", "small.mp4"), sorter.sort(grown, SortBy.SIZE).map { it.name })
    }

    @Test
    @Covers(17)
    fun closestFileMatchesK4() {
        val wrong = recording.closest.mapNotNull { case ->
            val folder = "closest-${case.name}".replace(" ", "-")
            val sortBy = SortBy.fromPrefValue(case.sortBy)
            val sorter = FileSorter()
            val shown = case.files.map { item(folder, it) }
            val sorted = sorter.sort(shown, sortBy)
            val closest = sorter.findClosest(sorted, item(folder, case.selected), sortBy)?.name ?: ""
            if (sorted == shown && closest == case.closest) null
            else "${case.name}: shown ${sorted.map { it.name }}, closest '$closest', K4 '${case.closest}'"
        }
        assertEquals(emptyList<String>(), wrong)
        check(recording.closest.isNotEmpty())
    }

    @Test
    @Covers(17)
    fun aSelectedFileStillInTheListStaysSelected() {
        val sorter = FileSorter()
        val mb = 1024L * 1024L
        val shown = sorter.sort(
            listOf(FileItem(url("kept", "alpha.mp4"), fileSize = 300 * mb), FileItem(url("kept", "bravo.mp4"), fileSize = 100 * mb)),
            SortBy.SIZE,
        )
        assertEquals(listOf("bravo.mp4", "alpha.mp4"), shown.map { it.name })
        assertEquals(shown[0], sorter.findClosest(shown, shown[0].copy(position = 5000L), SortBy.SIZE))
        assertEquals(shown[1], sorter.findClosest(shown, shown[1], SortBy.SIZE))
    }

    @Test
    @Covers(55)
    fun portraitFilesComeFirstByDefaultAndSortWithTheRestWhenPortraitFirstIsOff() {
        assertTrue(SelectedFolderOptions().showPortraitVideosFirst)
        val files = listOf(
            FileItem(url("off", "charlie.mp4"), lastModified = 1L),
            FileItem(url("off", "bravo.mp4"), lastModified = 3L, rotated = true),
            FileItem(url("off", "alpha.mp4"), lastModified = 2L),
        )
        mapOf(
            SortBy.NAME to listOf("alpha.mp4", "bravo.mp4", "charlie.mp4"),
            SortBy.DATE to listOf("charlie.mp4", "alpha.mp4", "bravo.mp4"),
        ).forEach { (sortBy, withTheRest) ->
            val portraitFirst = listOf("bravo.mp4") + withTheRest.filter { it != "bravo.mp4" }
            assertEquals("$sortBy", portraitFirst, FileSorter().sort(files, sortBy).map { it.name })
            assertEquals("$sortBy", withTheRest, FileSorter().sort(files, sortBy, portraitFirst = false).map { it.name })
        }
    }

    private fun javCase(vararg names: String) = names.map { FileItem(url("jav", it)) }

    private fun sortedNames(items: List<FileItem>, sortBy: SortBy) = FileSorter().sort(items.shuffled(java.util.Random(7)), sortBy).map { it.name }

    // DataStore.interleaveLists (DataStore.kt:319-342) on alternateVideoType's JAV and other lists (372-381): the shorter
    // list is the base, starting at index 1 when it is the JAV list, and the longer one goes in a place apart, one place
    // further each time the step passes the ratio
    @Test
    @Covers(57)
    fun byNameTheSmallerTypeIsSpreadThroughTheLarger() {
        val j = (1..4).map { "AB CDE-10$it.mp4" }
        val o = (1..7).map { "clip $it.mp4" }
        mapOf(
            listOf(j[0], o[0]) to listOf(j[0], o[0]),
            listOf(j[0], o[0], o[1], o[2]) to listOf(j[0], o[0], o[1], o[2]),
            listOf(j[0], j[1], o[0], o[1], o[2], o[3]) to listOf(j[0], o[0], o[1], j[1], o[2], o[3]),
            listOf(j[0], j[1], j[2]) + o.take(7) to listOf(j[0], o[0], o[1], o[2], j[1], o[3], o[4], j[2], o[5], o[6]),
            listOf(j[0], j[1], j[2], o[0]) to listOf(j[0], j[1], j[2], o[0]),
            j + listOf(o[0], o[1]) to listOf(j[0], j[1], o[0], j[2], j[3], o[1]),
            j to j,
            o to o,
        ).forEach { (names, expected) ->
            assertEquals("$names", expected, sortedNames(javCase(*names.toTypedArray()), SortBy.NAME))
        }
    }

    // the same step after the date comparator (DataStore.kt:417-420): the oldest JAV file, then the others in date order
    @Test
    @Covers(57)
    fun byDateTheSmallerTypeIsSpreadThroughTheLargerInDateOrder() {
        val items = listOf(
            FileItem(url("jav", "AB XYZ-2.mp4"), lastModified = 40L),
            FileItem(url("jav", "AB XYZ-1.mp4"), lastModified = 10L),
            FileItem(url("jav", "clip c.mp4"), lastModified = 30L),
            FileItem(url("jav", "clip a.mp4"), lastModified = 50L),
            FileItem(url("jav", "clip b.mp4"), lastModified = 20L),
            FileItem(url("jav", "clip d.mp4"), lastModified = 60L),
        )
        assertEquals(
            listOf("AB XYZ-1.mp4", "clip b.mp4", "clip c.mp4", "AB XYZ-2.mp4", "clip a.mp4", "clip d.mp4"),
            sortedNames(items, SortBy.DATE),
        )
    }

    // DataStore.interleaveListsBySize (DataStore.kt:365-370) for size and duration: unfinished JAV files in the
    // comparator's order (largest first), the other unfinished files reversed (smallest first), then the finished JAV
    // and the finished other files, each in the comparator's order
    @Test
    @Covers(57)
    fun bySizeAndDurationUnfinishedJavComesFirstLargestFirst() {
        val mb = 1024L * 1024L
        fun item(name: String, size: Long, finished: Boolean = false) =
            FileItem(url("jav", name), fileSize = size * mb, duration = size * 1000L, finished = finished)
        val items = listOf(
            item("AB XYZ-900.mp4", 900),
            item("AB XYZ-100.mp4", 100),
            item("AB XYZ-500.mp4", 500, finished = true),
            item("clip 800.mp4", 800),
            item("clip 300.mp4", 300),
            item("clip 200.mp4", 200),
            item("clip 600.mp4", 600, finished = true),
            item("clip 400.mp4", 400, finished = true),
        )
        val expected = listOf(
            "AB XYZ-900.mp4", "AB XYZ-100.mp4",
            "clip 200.mp4", "clip 300.mp4", "clip 800.mp4",
            "AB XYZ-500.mp4",
            "clip 600.mp4", "clip 400.mp4",
        )
        assertEquals(expected, sortedNames(items, SortBy.SIZE))
        assertEquals(expected, sortedNames(items, SortBy.DURATION))
        val onlyJav = items.filter { Jav.isJav(it.name) }
        assertEquals(listOf("AB XYZ-900.mp4", "AB XYZ-100.mp4", "AB XYZ-500.mp4"), sortedNames(onlyJav, SortBy.SIZE))
    }

    @Test
    fun sortByPreferenceValuesAreK4s() {
        assertEquals(SortBy.NAME, SortBy.fromPrefValue(K4Library.SORT_BY_NAME))
        assertEquals(SortBy.DATE, SortBy.fromPrefValue(K4Library.SORT_BY_DATE))
        assertEquals(SortBy.SIZE, SortBy.fromPrefValue(K4Library.SORT_BY_SIZE))
        assertEquals(SortBy.DURATION, SortBy.fromPrefValue(K4Library.SORT_BY_DURATION))
        assertEquals(SortBy.NAME, SortBy.fromPrefValue(""))
    }
}
