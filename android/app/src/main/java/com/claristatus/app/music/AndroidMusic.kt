// SPDX-License-Identifier: GPL-3.0-only
// Esei e957dc9 AndroidStreamHooks.initInnerTubeX, scoped to music selection.
package com.claristatus.app.music

import android.content.Context
import android.webkit.WebView
import com.claristatus.app.BuildConfig
import com.claristatus.app.music.potoken.PoTokenGenerator
import com.claristatus.app.music.potoken.PoTokenWebView

internal object AndroidMusic {
    private var installed = false

    @Synchronized
    fun install(app: Context) {
        if (installed) return
        val prefs = app.getSharedPreferences("music_player_config", Context.MODE_PRIVATE)
        val provider = if (BuildConfig.ESEI_GOOGLE_API_KEY.isNotBlank() &&
            BuildConfig.ESEI_REQUEST_KEY.isNotBlank() &&
            runCatching { WebView.getCurrentWebViewPackage() != null }.getOrDefault(false)
        ) PoTokenGenerator(
            createMinter = { PoTokenWebView.getNewPoTokenGenerator(app) }
        ).asTokenProvider() else null

        InnerTubeXResolver.init(app.cacheDir, object : InnerTubeXResolver.ConfigStore {
            override fun getString(key: String) = prefs.getString(key, null)
            override fun getLong(key: String) = if (prefs.contains(key)) prefs.getLong(key, 0L) else null
            override fun putString(key: String, value: String) = prefs.edit().putString(key, value).apply()
            override fun putLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()
        }, provider)
        installed = true
    }
}
