package com.kuet.gymtest.data

import android.content.Context

/** Remembers only whether the user chose offline (guest) mode. Nothing else is stored on the phone. */
class LocalStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("offline_mode", Context.MODE_PRIVATE)

    var isGuest: Boolean
        get() = prefs.getBoolean(KEY_GUEST, false)
        set(value) { prefs.edit().putBoolean(KEY_GUEST, value).apply() }

    private companion object {
        const val KEY_GUEST = "guest_mode"
    }
}