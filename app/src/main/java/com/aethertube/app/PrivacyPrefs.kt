package com.aethertube.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Privacy & feed filters. Every option here is a manual on/off toggle in
 * Settings > Player & Interface (General mods sheet), default off.
 */
object PrivacyPrefs {
    private const val PREFS = "privacy_prefs"
    private const val K_HIDE_SHORTS = "hide_shorts_feed"
    private const val K_HIDE_SUGGEST = "hide_suggestions"
    private const val K_INCOG = "incognito"
    private const val K_HIDE_HISTORY = "hide_history"

    private var prefs: SharedPreferences? = null

    var hideShorts by mutableStateOf(false)
        private set
    var hideSuggestions by mutableStateOf(false)
        private set
    var incognito by mutableStateOf(false)
        private set
    var hideHistory by mutableStateOf(false)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also {
            hideShorts = it.getBoolean(K_HIDE_SHORTS, false)
            hideSuggestions = it.getBoolean(K_HIDE_SUGGEST, false)
            incognito = it.getBoolean(K_INCOG, false)
            hideHistory = it.getBoolean(K_HIDE_HISTORY, false)
        }
    }

    fun updateHideShorts(on: Boolean) {
        hideShorts = on
        prefs?.edit()?.putBoolean(K_HIDE_SHORTS, on)?.apply()
    }

    fun updateHideSuggestions(on: Boolean) {
        hideSuggestions = on
        prefs?.edit()?.putBoolean(K_HIDE_SUGGEST, on)?.apply()
    }

    fun updateIncognito(on: Boolean) {
        incognito = on
        prefs?.edit()?.putBoolean(K_INCOG, on)?.apply()
    }

    fun updateHideHistory(on: Boolean) {
        hideHistory = on
        prefs?.edit()?.putBoolean(K_HIDE_HISTORY, on)?.apply()
    }
}
