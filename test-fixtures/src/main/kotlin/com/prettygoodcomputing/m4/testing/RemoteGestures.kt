package com.prettygoodcomputing.m4.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** K4 Remote's gesture pad, recorded by K4's GesturePadRecordingTest; remote-gestures.json is a byte-identical copy. */
object RemoteGestures {
    @Serializable
    data class Pointer(val id: Int, val x: Float, val y: Float, val major: Float)

    @Serializable
    data class Step(
        val t: Long,
        val action: String? = null,
        val index: Int? = null,
        val pointers: List<Pointer>? = null,
        val canceled: Boolean? = null,
        val vx: Float? = null,
        val vy: Float? = null,
        val slowTap: Boolean? = null,
        val touchEnabled: Boolean? = null,
    )

    @Serializable
    data class Output(
        val t: Long,
        val event: String,
        val gesture: String? = null,
        val distance: Float? = null,
        val velocity: Float? = null,
        val scale: Float? = null,
        val angle: Float? = null,
    )

    @Serializable
    data class Case(val name: String, val steps: List<Step>, val end: Long, val outputs: List<Output>)

    @Serializable
    data class Environment(
        val sdk: Int,
        val density: Float,
        val xdpi: Float,
        val width: Int,
        val height: Int,
        val touchSlop: Int,
        val moveSlop: Float,
        val palmSize: Float,
        val fingerMajor: Float,
        val palmMajor: Float,
    )

    @Serializable
    data class Recording(val about: String, val environment: Environment, val cases: List<Case>)

    fun load(): Recording {
        val text = RemoteGestures::class.java.getResource("/remote-gestures.json")?.readText()
            ?: error("remote-gestures.json is missing from test-fixtures' resources")
        return Json.decodeFromString(text)
    }
}
