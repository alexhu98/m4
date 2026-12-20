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

    // K4 picks in the comparator's order, which by size and duration is the shown order reversed; M4 picks the row
    // shown where the file was (P5-D63, P5-D98): delta and echo in place of K4's alpha, and none for golf, the last row
    private val closestNotAsK4 = mapOf("size between" to "delta.mp4", "size largest" to "", "duration between" to "echo.mp4")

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
            val expected = closestNotAsK4[case.name] ?: case.closest
            if (sorted == shown && closest == expected) null
            else "${case.name}: shown ${sorted.map { it.name }}, closest '$closest', expected '$expected', K4 '${case.closest}'"
        }
        assertEquals(emptyList<String>(), wrong)
        check(recording.closest.isNotEmpty())
        check(closestNotAsK4.keys.all { name -> recording.closest.any { it.name == name } })
    }

    @Test
    @Covers(17)
    fun aFileThatLeftTheListFallsToTheRowShownInItsPlace() {
        val names = listOf("AB CDE-101.mp4", "clip 1.mp4", "clip 2.mp4", "clip 3.mp4", "AB CDE-102.mp4", "clip 4.mp4", "clip 5.mp4", "AB CDE-103.mp4", "clip 6.mp4", "clip 7.mp4")
        val sorter = FileSorter()
        val before = sorter.sort(javCase(*names.toTypedArray()), SortBy.NAME)
        assertEquals(names, before.map { it.name })

        val deleted = before[7]
        val after = sorter.sort(before - deleted, SortBy.NAME)
        assertEquals("clip 6.mp4", after[7].name)
        assertEquals(after[7], sorter.findClosest(after, deleted, SortBy.NAME))

        val withoutFirst = sorter.sort(before - before[0], SortBy.NAME)
        assertEquals(withoutFirst[0], sorter.findClosest(withoutFirst, before[0], SortBy.NAME))
    }

    @Test
    @Covers(17)
    fun bySizeTheRowShownInItsPlaceIsTheNextLargerUnfinishedFile() {
        val mb = 1024L * 1024L
        fun item(name: String, size: Long, finished: Boolean = false) =
            FileItem(url("closest-size", name), fileSize = size * mb, duration = size * 1000L, finished = finished)
        val sorter = FileSorter()
        val before = sorter.sort(
            listOf(item("a.mp4", 100), item("b.mp4", 200), item("c.mp4", 300), item("d.mp4", 400), item("e.mp4", 500, finished = true)),
            SortBy.SIZE,
        )
        assertEquals(listOf("a.mp4", "b.mp4", "c.mp4", "d.mp4", "e.mp4"), before.map { it.name })

        val after = before.filter { it.name != "b.mp4" }
        assertEquals("c.mp4", sorter.findClosest(after, before[1], SortBy.SIZE)?.name)
        assertEquals("d.mp4 took c.mp4's place", "d.mp4", sorter.findClosest(before - before[2], before[2], SortBy.SIZE)?.name)
        assertEquals("never the last row", null, sorter.findClosest(before - before[3], before[3], SortBy.SIZE))
    }

    @Test
    @Covers(17)
    fun withPortraitFirstOffARotatedFileThatLeftFallsToTheRowInItsNamePlace() {
        val files = listOf(
            FileItem(url("closest-portrait", "alpha.mp4")),
            FileItem(url("closest-portrait", "bravo.mp4")),
            FileItem(url("closest-portrait", "charlie.mp4"), rotated = true),
            FileItem(url("closest-portrait", "delta.mp4")),
            FileItem(url("closest-portrait", "echo.mp4")),
        )
        val sorter = FileSorter()
        val before = sorter.sort(files, SortBy.NAME, portraitFirst = false)
        assertEquals(files, before)

        val after = before - files[2]
        assertEquals("delta.mp4", sorter.findClosest(after, files[2], SortBy.NAME, portraitFirst = false)?.name)
        assertEquals("portrait first, it was the first row", "alpha.mp4", sorter.findClosest(after, files[2], SortBy.NAME)?.name)
    }

    @Test
    @Covers(17)
    fun withTheScoresDroppedAFileThatLeftElevenIsPlacedAsTheElevenWereSorted() {
        val mb = 1024L * 1024L
        val files = (1..11).map {
            FileItem(url("closest-rescored", "f$it.mp4"), fileSize = it * 100 * mb, duration = if (it == 6) 1L else it * 100_000L)
        }
        val sorter = FileSorter()
        val before = sorter.sort(files, SortBy.SIZE)
        assertEquals(listOf("f6.mp4", "f1.mp4"), before.take(2).map { it.name })
        sorter.sort(listOf(FileItem(url("closest-other", "x.mp4")), FileItem(url("closest-other", "y.mp4"))), SortBy.NAME)

        assertEquals("f1.mp4", sorter.findClosest(before - before[0], before[0], SortBy.SIZE)?.name)
    }

    @Test
    @Covers(17)
    fun aFileThatLeftLeavesNoScoresForTheNextSortOfTheRest() {
        val mb = 1024L * 1024L
        val files = (1..11).map {
            FileItem(url("closest-unscored", "f$it.mp4"), fileSize = it * 100 * mb, duration = if (it == 6) 1L else it * 100_000L)
        }
        val sorter = FileSorter()
        val before = sorter.sort(files, SortBy.SIZE)
        sorter.clearScores()
        val after = before - before.last()
        sorter.findClosest(after, before.last(), SortBy.SIZE)

        assertEquals(FileSorter().sort(after, SortBy.SIZE).map { it.name }, sorter.sort(after, SortBy.SIZE).map { it.name })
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

    private fun sized(name: String, sizeMb: Long, duration: Long) = FileItem(url("jav-alone", name), fileSize = sizeMb * 1024L * 1024L, duration = duration)

    private val bySizeFolder = listOf(
        sized("AB XYZ-101.mp4", 800, 400_000L),
        sized("AB XYZ-102.mp4", 500, 1_000L),
        sized("AB XYZ-103.mp4", 300, 1_000_000L),
        sized("AB XYZ-104.mp4", 200, 200_000L),
        sized("clip a.mp4", 1000, 500_000L),
        sized("clip b.mp4", 600, 4_000L),
        sized("clip c.mp4", 400, 996_000L),
        sized("clip d.mp4", 100, 100_000L),
        sized("clip e.mp4", 700, 350_000L),
        sized("clip f.mp4", 250, 125_000L),
        sized("clip g.mp4", 150, 75_000L),
        sized("clip h.mp4", 900, 450_000L),
    )

    private val byDurationFolder = listOf(
        sized("AB XYZ-101.mp4", 1000, 300_000L),
        sized("AB XYZ-102.mp4", 5, 800_000L),
        sized("AB XYZ-103.mp4", 400, 500_000L),
        sized("AB XYZ-104.mp4", 200, 100_000L),
        sized("clip a.mp4", 500, 1_000_000L),
        sized("clip b.mp4", 5, 700_000L),
        sized("clip c.mp4", 995, 200_000L),
        sized("clip d.mp4", 300, 100_000L),
        sized("clip e.mp4", 350, 600_000L),
        sized("clip f.mp4", 250, 400_000L),
        sized("clip g.mp4", 150, 250_000L),
        sized("clip h.mp4", 450, 900_000L),
    )

    private val javBySize = listOf("AB XYZ-101.mp4", "AB XYZ-102.mp4", "AB XYZ-103.mp4", "AB XYZ-104.mp4")
    private val javByDuration = listOf("AB XYZ-102.mp4", "AB XYZ-103.mp4", "AB XYZ-101.mp4", "AB XYZ-104.mp4")

    @Test
    @Covers(414)
    fun bySizeAJavFileAtAnExtremeDurationKeepsItsSizePlaceWhileAnOtherFileTakesTheNudge() {
        val others = listOf("clip b.mp4", "clip d.mp4", "clip g.mp4", "clip f.mp4", "clip e.mp4", "clip h.mp4", "clip c.mp4", "clip a.mp4")
        assertEquals(javBySize + others, sortedNames(bySizeFolder, SortBy.SIZE))
    }

    @Test
    @Covers(414)
    fun byDurationAJavFileAtAnExtremeSizeKeepsItsDurationPlaceWhileAnOtherFileTakesTheNudge() {
        val others = listOf("clip b.mp4", "clip d.mp4", "clip g.mp4", "clip f.mp4", "clip e.mp4", "clip h.mp4", "clip c.mp4", "clip a.mp4")
        assertEquals(javByDuration + others, sortedNames(byDurationFolder, SortBy.DURATION))
    }

    @Test
    @Covers(414)
    fun withTenFilesNoFileTakesTheNudge() {
        val ten = setOf("clip f.mp4", "clip g.mp4")
        assertEquals(
            javBySize + listOf("clip d.mp4", "clip c.mp4", "clip b.mp4", "clip e.mp4", "clip h.mp4", "clip a.mp4"),
            sortedNames(bySizeFolder.filter { it.name !in ten }, SortBy.SIZE),
        )
        assertEquals(
            javByDuration + listOf("clip d.mp4", "clip c.mp4", "clip e.mp4", "clip b.mp4", "clip h.mp4", "clip a.mp4"),
            sortedNames(byDurationFolder.filter { it.name !in ten }, SortBy.DURATION),
        )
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
