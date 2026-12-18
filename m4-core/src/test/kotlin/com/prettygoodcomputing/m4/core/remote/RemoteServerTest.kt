package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.core.remote.ServerRig.Companion.CODE
import com.prettygoodcomputing.m4.core.store.KeyValueEditor
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteProtocol
import com.prettygoodcomputing.m4.protocol.RemoteStatus
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Random

/** K4's RemoteControlServer's requests and replies, against a real server on localhost. */
class RemoteServerTest {

    private val rigs = mutableListOf<ServerRig>()

    private fun rig(port: Int = 0, mainThread: Timers? = null) = ServerRig(port, mainThread).also { rigs += it }

    @After
    fun tearDown() {
        rigs.forEach { it.close() }
    }

    @Test
    @Covers(307)
    fun thePairingCodeIsSixRandomDigitsMadeOnceAndKept() {
        val store = MemoryStore()
        val code = RemoteServer.pairingCode(store, Random(1))
        assertTrue(code, Regex("[0-9]{6}").matches(code))
        assertEquals(code, store.values[RemoteServer.PREF_PAIRING_CODE])
        assertEquals(code, RemoteServer.pairingCode(store, Random(2)))
        val small = MemoryStore()
        assertEquals("000042", RemoteServer.pairingCode(small, FixedRandom(42)))
    }

    @Test
    @Covers(307)
    fun aWrongOrMissingCodeIsRefusedAndTouchesNothing() {
        val rig = rig().start()
        rig.main.run { rig.server.inFront = true }
        for (reply in listOf(
            rig.get(RemoteProtocol.PATH_STATUS, code = null),
            rig.get(RemoteProtocol.PATH_STATUS, code = "654321"),
            rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_PLAY, code = "654321"),
            rig.post(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_WAKE, code = null),
        )) {
            assertEquals(401, reply.code)
            assertEquals("Wrong pairing code", reply.body)
        }
        rig.main.run {}
        assertEquals(emptyList<RemoteCommand>(), rig.listener.commands.toList())
        assertFalse(rig.server.connected)
        assertEquals(emptyList<Long>(), rig.wifi.acquired.toList())
    }

    @Test
    @Covers(308)
    fun theCodeMayComeInTheQueryButTheHeaderWins() {
        val rig = rig().start()
        assertEquals(200, rig.get("${RemoteProtocol.PATH_STATUS}?code=$CODE", code = null).code)
        assertEquals(401, rig.get("${RemoteProtocol.PATH_STATUS}?code=654321", code = null).code)
        assertEquals(401, rig.get("${RemoteProtocol.PATH_STATUS}?code=$CODE", code = "654321").code)
        val reply = rig.post("${RemoteProtocol.PATH_COMMAND}${RemoteProtocol.COMMAND_JUMP}?code=$CODE&distance=-120&velocity=800", code = null)
        assertEquals(200, reply.code)
        assertEquals(listOf<RemoteCommand>(RemoteCommand.Jump(-120f, 800f)), rig.listener.commands.toList())
    }

    @Test
    @Covers(309)
    fun theServerListensAdvertisesItsPortAndStops() {
        assertEquals(8766, M4RemoteService.PORT)
        assertEquals("_m4remote._tcp", M4RemoteService.SERVICE_TYPE)
        assertEquals("M4 Pixel 9", M4RemoteService.serviceName("Pixel 9"))
        assertEquals(5000, RemoteServer.SOCKET_READ_TIMEOUT)
        val rig = rig().start()
        val port = rig.server.listeningPort
        assertTrue(rig.server.isAlive)
        assertEquals(listOf(port), rig.advertiser.registered.toList())
        rig.start()
        assertEquals(port, rig.server.listeningPort)
        assertEquals(listOf(port), rig.advertiser.registered.toList())
        assertEquals(200, rig.status().code)
        rig.main.run { rig.server.stopServer() }
        rig.main.run { rig.server.stopServer() }
        assertEquals(1, rig.advertiser.unregistered)
        assertFalse(rig.server.isAlive)
        val refused = runCatching { Socket(ServerRig.HOST, port).close() }.exceptionOrNull()
        assertTrue("$refused", refused is ConnectException)
    }

    @Test
    @Covers(309)
    fun anIdleConnectionIsClosedAfterFiveSeconds() {
        val rig = rig().start()
        Socket(ServerRig.HOST, rig.server.listeningPort).use { socket ->
            socket.soTimeout = 15000
            val start = System.nanoTime()
            assertEquals(-1, socket.getInputStream().read())
            val elapsed = (System.nanoTime() - start) / 1_000_000
            assertTrue("closed after $elapsed ms", elapsed in 4500L..10000L)
        }
    }

    @Test
    @Covers(309)
    fun aStartOnATakenPortIsOnlyLogged() {
        ServerSocket(0, 1, InetAddress.getByName(ServerRig.HOST)).use { taken ->
            val rig = rig(port = taken.localPort)
            rig.start()
            assertFalse(rig.server.isAlive)
            assertEquals(listOf("startServer() failed"), rig.warnings.toList())
            assertEquals(emptyList<Int>(), rig.advertiser.registered.toList())
            rig.main.run { rig.server.stopServer() }
            assertEquals(0, rig.advertiser.unregistered)
        }
    }

    @Test
    @Covers(311)
    fun theStatusIsReadOnTheMainThreadAsJson() {
        val rig = rig().start()
        rig.listener.status = RemoteStatus(
            active = true, title = "Clip", position = 61000, duration = 600000, playing = true, speed = 2f,
        )
        val reply = rig.status()
        assertEquals(200, reply.code)
        assertEquals("application/json", reply.contentType)
        val status = reply.status
        assertEquals(rig.listener.status.copy(version = status.version), status)
        assertTrue(status.version > 1)
    }

    @Test
    @Covers(311)
    fun aMainThreadThatDoesNotAnswerInTwoSecondsIsPlayerBusy() {
        val stuck = Timers { _, _ -> Cancelable {} }
        val rig = rig(mainThread = stuck).start()
        val start = System.nanoTime()
        val reply = rig.status()
        val elapsed = (System.nanoTime() - start) / 1_000_000
        assertEquals(503, reply.code)
        assertEquals("Player busy", reply.body)
        assertTrue("answered after $elapsed ms", elapsed in 1900L..6000L)
        assertEquals(503, rig.command(RemoteProtocol.COMMAND_PLAY).code)
    }

    @Test
    @Covers(313)
    fun aCommandRunsOnTheMainThreadAndTheReplyShowsIt() {
        val rig = rig().start()
        rig.listener.onCommand = { rig.listener.status = rig.listener.status.copy(active = true, playing = true) }
        val reply = rig.command(RemoteProtocol.COMMAND_NEXT, "?finished=1&distance=200&velocity=900")
        assertEquals(200, reply.code)
        assertTrue(reply.status.playing)
        val pinch = rig.command(RemoteProtocol.COMMAND_PINCH, "?scale=150&angle=-50")
        assertEquals(200, pinch.code)
        assertEquals(
            listOf(RemoteCommand.Next(true, 200f, 900f), RemoteCommand.Pinch(1.5f, -50f)),
            rig.listener.commands.toList(),
        )
        // every command the shared protocol names is answered, the ones M4 drops (P6-D15) included
        for (name in RemoteProtocol.COMMANDS) {
            assertEquals(name, 200, rig.command(name).code)
        }
    }

    @Test
    @Covers(313)
    fun anUnknownCommandOrPathIsNotFound() {
        val rig = rig().start()
        rig.main.run { rig.server.inFront = true }
        assertEquals(ServerRig.Reply(404, "Unknown command bogus", "text/plain"), rig.command("bogus"))
        for (reply in listOf(
            rig.get(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_PLAY),
            rig.get(RemoteProtocol.PATH_COMMAND + RemoteProtocol.COMMAND_WAKE),
            rig.get("/api/other"),
            rig.post("/"),
        )) {
            assertEquals(404, reply.code)
            assertEquals("Not found", reply.body)
        }
        rig.main.run {}
        assertEquals(emptyList<RemoteCommand>(), rig.listener.commands.toList())
        assertEquals(emptyList<Long>(), rig.wifi.acquired.toList())
    }

    private class MemoryStore : KeyValueStore {
        val values = mutableMapOf<String, Any?>()

        override fun all(): Map<String, Any?> = values.toMap()
        override fun getString(key: String): String? = values[key] as String?
        override fun getLong(key: String, default: Long): Long = values[key] as Long? ?: default
        override fun getInt(key: String, default: Int): Int = values[key] as Int? ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as Boolean? ?: default

        override fun edit(changes: KeyValueEditor.() -> Unit) {
            object : KeyValueEditor {
                override fun putString(key: String, value: String) {
                    values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values -= key
                }
            }.changes()
        }
    }

    private class FixedRandom(private val value: Int) : Random() {
        override fun nextInt(bound: Int) = value
    }
}
