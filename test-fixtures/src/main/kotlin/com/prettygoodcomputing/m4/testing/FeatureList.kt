package com.prettygoodcomputing.m4.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Feature(val n: Int, val pick: String, val phase: Int?, val test: String?)

object FeatureList {
    fun load(file: File): List<Feature> = Json.decodeFromString(file.readText())
}
