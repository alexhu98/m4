package com.prettygoodcomputing.m4.store

import android.content.Context
import android.content.SharedPreferences
import com.prettygoodcomputing.m4.core.store.KeyValueEditor
import com.prettygoodcomputing.m4.core.store.KeyValueStore
import com.prettygoodcomputing.m4.core.store.KeyValueStores

/** The saved-data files as SharedPreferences, with K4's file names; writes go out with apply(), as K4's do. */
class SharedPreferencesStores(context: Context) : KeyValueStores {
    private val context = context.applicationContext

    override fun open(name: String): KeyValueStore = SharedPreferencesStore(context.getSharedPreferences(name, Context.MODE_PRIVATE))
}

private class SharedPreferencesStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun all(): Map<String, Any?> = prefs.all

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    override fun edit(changes: KeyValueEditor.() -> Unit) {
        val editor = prefs.edit()
        object : KeyValueEditor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun putLong(key: String, value: Long) {
                editor.putLong(key, value)
            }

            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }

            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }

            override fun remove(key: String) {
                editor.remove(key)
            }
        }.changes()
        editor.apply()
    }
}
