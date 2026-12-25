package com.netbox.app.common

import com.netbox.app.backend.NetworkPrefs

/** SharedPreferences-compatible facade over the common key-value store. */
object LocalPrefs {
    fun getBoolean(key: String, default: Boolean = false): Boolean = NetworkPrefs.getBoolean(key, default)
    fun getString(key: String, default: String = ""): String = NetworkPrefs.getString(key, default)
    fun getInt(key: String, default: Int = 0): Int = NetworkPrefs.getInt(key, default)
    fun edit(): Editor = Editor

    object Editor {
        fun putBoolean(key: String, value: Boolean): Editor = also { NetworkPrefs.putBoolean(key, value) }
        fun putString(key: String, value: String): Editor = also { NetworkPrefs.putString(key, value) }
        fun putInt(key: String, value: Int): Editor = also { NetworkPrefs.putInt(key, value) }
        fun apply() {}
    }
}
