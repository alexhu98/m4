package com.prettygoodcomputing.m4.core.store

/** One saved-data file, as one SharedPreferences file is on Android, so the store's rules run on the JVM. */
interface KeyValueStore {
    fun all(): Map<String, Any?>
    fun getString(key: String): String?
    fun getLong(key: String, default: Long): Long
    fun edit(changes: KeyValueEditor.() -> Unit)
}

interface KeyValueEditor {
    fun putString(key: String, value: String)
    fun putLong(key: String, value: Long)
    fun remove(key: String)
}

fun interface KeyValueStores {
    fun open(name: String): KeyValueStore
}
