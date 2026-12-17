// SPDX-License-Identifier: GPL-3.0-only
// Esei e957dc9 Innertube.kt, anonymous Android session. Never persist a visitor or user cookie.
package com.claristatus.app.music

import kotlinx.serialization.json.*
import okhttp3.Request

internal object Visitor {
    @Volatile private var current: String? = null
    fun observe(value: String?) {
        if (!value.isNullOrBlank()) current = value
    }

    fun id(): String? {
        current?.let { return it }
        val request = Request.Builder().url("https://www.youtube.com/sw.js_data")
            .header("User-Agent", AGENT).build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) observe(findVisitorData(Json.parseToJsonElement(body.substringAfter("\n", body.drop(5)))))
            }
        } catch (_: Exception) {
            // InnerTubeX can still resolve public tracks without visitor data.
        }
        return current
    }
    private fun findVisitorData(element: JsonElement): String? = when (element) {
        is JsonArray -> element.firstNotNullOfOrNull { findVisitorData(it) }
        is JsonPrimitive -> element.contentOrNull?.takeIf { VISITOR_DATA.matches(it) }
        else -> null
    }

    /** Protobuf-in-base64; always this shape, and nothing else in there is. */
    private val VISITOR_DATA = Regex("""Cg[A-Za-z0-9_%-]{40,}""")
}
