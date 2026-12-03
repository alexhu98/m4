package com.prettygoodcomputing.m4.protocol

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteStatusJsonTest {

    private val k4Gson = Gson()
    private val playing = RemoteStatus(
        active = true,
        title = "Tom & Jerry <1940> \"Puss Gets the Boot\" ×",
        position = 754_321L,
        duration = 3_600_000L,
        playing = true,
        repeat = true,
        repeatFast = false,
        speed = 1.5f,
        version = 42L,
    )

    @Test
    fun readsWhatK4Sends() {
        assertEquals(playing, RemoteStatus.fromJson(k4Gson.toJson(playing)))
        assertEquals(RemoteStatus(), RemoteStatus.fromJson(k4Gson.toJson(RemoteStatus())))
    }

    @Test
    fun k4ReadsWhatM4Sends() {
        assertEquals(playing, k4Gson.fromJson(playing.toJson(), RemoteStatus::class.java))
    }

    @Test
    fun sendsEveryFieldK4Sends() {
        listOf(playing, RemoteStatus()).forEach {
            assertEquals(JsonParser.parseString(k4Gson.toJson(it)), JsonParser.parseString(it.toJson()))
        }
    }

    @Test
    fun readsK4StatusText() {
        val text = """{"active":true,"title":"a&b","position":5,"duration":10,"playing":false,""" +
            """"repeat":false,"repeatFast":true,"speed":1.0,"version":7}"""
        assertEquals(
            RemoteStatus(active = true, title = "a&b", position = 5, duration = 10, repeatFast = true, version = 7),
            RemoteStatus.fromJson(text),
        )
    }

    @Test
    fun missingFieldsTakeTheirDefaultsAndUnknownOnesAreIgnored() {
        assertEquals(RemoteStatus(title = "x"), RemoteStatus.fromJson("""{"title":"x","newer":1}"""))
    }

    @Test(expected = SerializationException::class)
    fun badTextThrows() {
        RemoteStatus.fromJson("<html>")
    }
}
