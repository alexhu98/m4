package com.prettygoodcomputing.m4.core.streaming

import com.prettygoodcomputing.m4.testing.Covers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingServerTest {
    private val servers = mutableListOf<MediaServer>()
    private var setting = ""
    private val server = StreamingServer({ setting }, MediaServer.testLog())

    private fun up(): MediaServer = MediaServer().also { servers += it }

    private fun use(vararg paths: String) {
        setting = paths.joinToString(", ")
    }

    private fun refreshTimed(): Pair<String, Long> {
        val start = System.nanoTime()
        val active = runBlocking { server.refresh() }
        return active to (System.nanoTime() - start) / 1_000_000
    }

    @After
    fun tearDown() {
        servers.forEach { it.close() }
    }

    @Test
    @Covers(81)
    fun settingListsTheMainServerFirstThenBackupsAfterCommas() {
        assertEquals(
            listOf("http://192.0.2.1:8003/", "http://192.0.2.2:8003/", "http://192.0.2.3/"),
            ServerPaths.parse(" http://192.0.2.1:8003/ ,http://192.0.2.2:8003,, http://192.0.2.3/ "),
        )
        assertEquals(emptyList<String>(), ServerPaths.parse(""))
        assertEquals(emptyList<String>(), ServerPaths.parse(" , "))

        use("http://192.0.2.1:8003", "http://192.0.2.2:8003/")
        assertEquals("http://192.0.2.1:8003/", server.primary())
        assertEquals("http://192.0.2.1:8003/", server.getActive())
    }

    @Test
    @Covers(81)
    fun anUnsetSettingHasNoServer() {
        assertEquals("", server.primary())
        assertEquals("", server.getActive())
        assertEquals("", runBlocking { server.refresh() })
        assertEquals("http://192.0.2.1:8003/media/t/a.mp4", server.resolve("http://192.0.2.1:8003/media/t/a.mp4"))
    }

    @Test
    @Covers(102)
    fun theFirstServerThatAnswersInListedOrderIsUsed() {
        val main = up().apply { mediaDelayMillis = 500 }
        val backup = up()
        use(main.path, backup.path)

        assertEquals(main.path, refreshTimed().first)
        assertEquals(1, main.count("/api/media"))
        assertEquals(1, backup.count("/api/media"))
    }

    @Test
    @Covers(102)
    fun aMainServerThatIsDownOrFailsGivesWayToTheBackup() {
        val failing = up().apply { codes["/api/media"] = 500 }
        val backup = up()

        use(MediaServer.down(), backup.path)
        assertEquals(backup.path, runBlocking { server.refresh() })
        assertEquals(backup.path, server.getActive())

        use(failing.path, backup.path)
        assertEquals(backup.path, runBlocking { server.refresh() })
    }

    @Test
    @Covers(102)
    fun serversAreProbedAtOnceAndOneThatDoesNotAnswerIsDroppedAfterTheTimeout() {
        val silent1 = up().apply { mediaDelayMillis = 4_000 }
        val silent2 = up().apply { mediaDelayMillis = 4_000 }
        val third = up()
        use(silent1.path, silent2.path, third.path)

        val (active, millis) = refreshTimed()

        assertEquals(third.path, active)
        assertTrue("took $millis ms", millis >= StreamingServer.PROBE_TIMEOUT - 100)
        assertTrue("took $millis ms, so the probes ran one after another", millis < 2 * StreamingServer.PROBE_TIMEOUT - 100)
    }

    @Test
    @Covers(102)
    fun aMainServerThatAnswersDoesNotWaitForSlowBackups() {
        val main = up()
        val slow = up().apply { mediaDelayMillis = 4_000 }
        use(main.path, slow.path)
        runBlocking { server.refresh() }

        val (active, millis) = refreshTimed()

        assertEquals(main.path, active)
        assertTrue("took $millis ms", millis < StreamingServer.PROBE_TIMEOUT - 300)
    }

    @Test
    @Covers(102)
    fun whenNoServerAnswersTheMainOneIsUsed() {
        val main = MediaServer.down()
        use(main, MediaServer.down())

        assertEquals(main, runBlocking { server.refresh() })
        assertEquals(main, server.getActive())
    }

    @Test
    @Covers(102)
    fun oneServerIsNeverProbed() {
        val only = up()
        use(only.path)

        assertEquals(only.path, runBlocking { server.refresh() })
        assertEquals(emptyList<String>(), only.targets)
    }

    @Test
    @Covers(103)
    fun linksSavedWithTheMainServerGoToTheServerThatAnswered() {
        val main = MediaServer.down()
        val backup = up()
        use(main, backup.path)
        val link = "${main}media/t/a%20b.mp4"

        assertEquals(link, server.resolve(link))
        runBlocking { server.refresh() }

        assertEquals("${backup.path}media/t/a%20b.mp4", server.resolve(link))
        assertEquals("http://192.0.2.9:8003/media/t/a.mp4", server.resolve("http://192.0.2.9:8003/media/t/a.mp4"))
        assertEquals("content://com.android.externalstorage.documents/x", server.resolve("content://com.android.externalstorage.documents/x"))
    }

    @Test
    @Covers(103)
    fun linksStayOnTheMainServerOnceItAnswersAgain() {
        val main = up().apply { codes["/api/media"] = 503 }
        val backup = up()
        use(main.path, backup.path)
        val link = "${main.path}media/t/a.mp4"
        runBlocking { server.refresh() }
        assertEquals("${backup.path}media/t/a.mp4", server.resolve(link))

        main.codes.remove("/api/media")
        runBlocking { server.refresh() }

        assertEquals(link, server.resolve(link))
    }
}
