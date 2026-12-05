package com.prettygoodcomputing.m4.core.streaming

import com.prettygoodcomputing.m4.core.store.StreamingAction
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.core.store.StreamingResult
import com.prettygoodcomputing.m4.testing.Covers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingMediaTest {
    private val servers = mutableListOf<MediaServer>()
    private val errors = mutableListOf<Throwable>()
    private var setting = ""
    private val server = StreamingServer({ setting }, MediaServer.testLog(errors))
    private val media = StreamingMedia(server, MediaServer.testLog(errors))

    private fun up(): MediaServer = MediaServer().also { servers += it }

    private fun use(vararg paths: String) {
        setting = paths.joinToString(",")
    }

    private val filesJson = """
        [
          {"url": "media/t/a.mp4", "fileSize": 1000, "lastModified": 1700000000000, "duration": 61, "width": 1920, "height": 1080, "extra": 1},
          {"url": "media/t/b%20c.mp4", "fileSize": 2000, "lastModified": 1700000001000, "duration": 5, "width": 720, "height": 1280},
          {"url": "media/t/d.mp4"}
        ]
    """.trimIndent()

    private val files = listOf(
        StreamingFile("media/t/a.mp4", 1000, 1_700_000_000_000, 61, 1920, 1080),
        StreamingFile("media/t/b%20c.mp4", 2000, 1_700_000_001_000, 5, 720, 1280),
        StreamingFile("media/t/d.mp4", 0, 0, 0, 0, 0),
    )

    @After
    fun tearDown() {
        servers.forEach { it.close() }
    }

    @Test
    @Covers(104)
    fun theFolderListComesFromApiMediaAsTheFoldersScreenSavesIt() {
        val main = up().apply { bodies["/api/media"] = """[{"url": "media/t", "name": "t"}, {"url": "media/a%20b", "name": "a b"}]""" }
        use(main.path)

        assertEquals(listOf("${main.path}media/t/-/t", "${main.path}media/a%20b/-/a b"), runBlocking { media.folders() })
        assertEquals(listOf("/api/media"), main.targets)
    }

    @Test
    @Covers(104)
    fun noFolderListWithoutAServerOrWhenItIsDown() {
        assertEquals(emptyList<String>(), runBlocking { media.folders() })

        use(MediaServer.down())
        assertEquals(emptyList<String>(), runBlocking { media.folders() })

        val broken = up().apply { bodies["/api/media"] = "not json" }
        use(broken.path)
        assertEquals(emptyList<String>(), runBlocking { media.folders() })
    }

    @Test
    @Covers(105)
    fun aFoldersFilesComeFromApiMediaByName() {
        val main = up().apply {
            bodies["/api/media/t"] = filesJson
            bodies["/api/media/a%20b"] = "[]"
        }
        use(main.path)

        assertEquals(files, runBlocking { media.list("t") })
        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("a b") })
        assertEquals(listOf("/api/media/t", "/api/media/a%20b"), main.targets)
        assertEquals(main.path, media.serverPath())
    }

    @Test
    @Covers(105)
    fun aFailedFileListIsEmpty() {
        val main = up().apply { codes["/api/media/t"] = 404 }
        use(main.path)

        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })
        assertEquals(1, errors.size)
    }

    @Test
    @Covers(107)
    fun requestsWaitThreeSecondsToConnect() {
        assertEquals(3_000, media.client.connectTimeoutMillis)
        assertEquals(10_000, media.client.readTimeoutMillis)
    }

    @Test
    @Covers(107)
    fun aFailedRequestIsRetriedOnceOnTheServerThatAnswersNow() {
        val main = MediaServer.down()
        val backup = up().apply { bodies["/api/media/t"] = filesJson }
        use(main, backup.path)

        assertEquals(files, runBlocking { media.list("t") })

        assertEquals(listOf("/api/media", "/api/media/t"), backup.targets)
        assertEquals(backup.path, server.getActive())
        assertEquals(main, media.serverPath())
    }

    @Test
    @Covers(107)
    fun theRetryIsMadeOnlyOnce() {
        val backup = up().apply { dropped += "/api/media/t" }
        use(MediaServer.down(), backup.path)

        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })

        assertEquals(1, backup.count("/api/media/t"))
    }

    @Test
    @Covers(107)
    fun aResponseCutOffMidwayIsNotRetried() {
        val main = up().apply {
            bodies["/api/media/t"] = filesJson
            cut += "/api/media/t"
        }
        val backup = up().apply { bodies["/api/media/t"] = filesJson }
        use(main.path, backup.path)

        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })

        assertEquals(listOf("/api/media/t"), main.targets)
        assertEquals(emptyList<String>(), backup.targets)
        assertEquals(1, errors.size)
    }

    @Test
    @Covers(107)
    fun noRetryWhenNoOtherServerAnswers() {
        val main = MediaServer.down()
        use(main, MediaServer.down())
        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })
        assertEquals(main, server.getActive())

        val only = MediaServer.down()
        use(only)
        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })
        assertTrue(errors.isNotEmpty())
    }

    @Test
    @Covers(107)
    fun anErrorStatusIsNotRetried() {
        val main = up().apply { codes["/api/media/t"] = 500 }
        val backup = up()
        use(main.path, backup.path)

        assertEquals(emptyList<StreamingFile>(), runBlocking { media.list("t") })

        assertEquals(listOf("/api/media/t"), main.targets)
        assertEquals(emptyList<String>(), backup.targets)
    }

    @Test
    fun anActionIsPostedToApiMediaWithItsFilesAsK4SendsIt() {
        val main = up().apply { bodies["/api/media"] = """{"success": true, "message": "moved 2", "extra": 1}""" }
        use(main.path)
        val list = listOf("${main.path}media/t/a.mp4", "${main.path}media/t/b%20c.mp4")

        assertEquals(StreamingResult(true, "moved 2"), runBlocking { media.execute(StreamingAction.MOVE, list) })

        val post = main.posts.single()
        assertEquals("/api/media", post.target)
        assertEquals("""{"action":"MOVE","list":["${main.path}media/t/a.mp4","${main.path}media/t/b%20c.mp4"]}""", post.body)
        assertEquals("application/json", post.contentType)
        assertEquals("application/json", post.accept)
    }

    @Test
    fun eachActionSendsK4sName() {
        val main = up().apply { bodies["/api/media"] = """{"success": false, "message": "no"}""" }
        use(main.path)

        assertEquals(StreamingResult(false, "no"), runBlocking { media.execute(StreamingAction.FLAG, listOf("x")) })
        runBlocking { media.execute(StreamingAction.DELETE, listOf("x")) }

        assertEquals(listOf("""{"action":"FLAG","list":["x"]}""", """{"action":"DELETE","list":["x"]}"""), main.posts.map { it.body })
    }

    @Test
    fun noResultWithoutAServerWhenItIsDownOrWhenItFails() {
        assertNull(runBlocking { media.execute(StreamingAction.DELETE, listOf("x")) })

        use(MediaServer.down())
        assertNull(runBlocking { media.execute(StreamingAction.DELETE, listOf("x")) })

        val failing = up().apply { codes["/api/media"] = 500 }
        use(failing.path)
        assertNull(runBlocking { media.execute(StreamingAction.DELETE, listOf("x")) })

        val broken = up().apply { bodies["/api/media"] = "not json" }
        use(broken.path)
        assertNull(runBlocking { media.execute(StreamingAction.DELETE, listOf("x")) })
    }

    @Test
    fun aPostThatGetsNoResponseIsRetriedOnTheServerThatAnswersNow() {
        val backup = up().apply { bodies["/api/media"] = """{"success": true, "message": ""}""" }
        val main = MediaServer.down()
        use(main, backup.path)

        assertEquals(StreamingResult(true, ""), runBlocking { media.execute(StreamingAction.FLAG, listOf("${main}media/t/a.mp4")) })

        assertEquals(listOf("""{"action":"FLAG","list":["${main}media/t/a.mp4"]}"""), backup.posts.map { it.body })
    }
}
