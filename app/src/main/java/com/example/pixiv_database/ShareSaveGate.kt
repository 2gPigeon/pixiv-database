package com.example.pixiv_database

import android.content.Context

object ShareSaveGate {
    private const val PREFS = "share_save_gate"
    private const val KEY_SAVING = "saving"

    fun tryAcquire(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(this) {
            if (prefs.getBoolean(KEY_SAVING, false)) {
                return false
            }
            prefs.edit().putBoolean(KEY_SAVING, true).apply()
            return true
        }
    }

    fun release(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SAVING, false)
            .apply()
    }
}
