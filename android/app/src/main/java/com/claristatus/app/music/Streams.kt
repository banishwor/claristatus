// SPDX-License-Identifier: GPL-3.0-only
// Adapted from banishwor/esei e957dc9, InnerTubeXResolver and StreamResolver.
package com.claristatus.app.music

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.*
import com.metrolist.innertubex.extraction.*
import com.metrolist.innertubex.models.YouTubeLocale
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.*
import org.schabi.newpipe.extractor.stream.DeliveryMethod

internal data class Source(val url: String, val headers: Map<String, String>, val ext: String)

internal object Tube {
    private val http = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) { requestTimeoutMillis = 30_000 }
    }
    private val log = InnerTubeLogger { }
    private val api = InnerTube(http, logger = log).apply { locale = YouTubeLocale(gl = "IN", hl = "en") }
    private val config = RemotePlayerConfigStore(http, object : PlayerConfigRepository {
        override val enabled = false
        override val sourceUrl = ""
        override val defaultSourceUrl = ""
        override var cachedJson = ""
        override var cachedAtMs = 0L
        override var cachedSourceUrl = ""
        override var cachedEtag = ""
    }, log)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(http, api, config, log),
        cipherService = YouTubeCipherService(http, config, log),
        innerTube = api, logger = log,
        tokenProvider = object : TokenProvider {
            override val capabilities = TokenProviderCapabilities(providers = emptySet(), usesWebView = false)
            override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? = null
            override suspend fun close() {}
        }
    )

    suspend fun resolve(id: String): Source {
        val stream = extractor.extract(
            videoId = id, hints = ContentHints(isUploaded = null)
                .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
            excludedClients = emptySet(), audioQuality = AudioQuality.MP4,
            clientPlaybackNonce = generateClientPlaybackNonce()
        ) ?: throw MusicError("No playable stream")
        return Source(stream.audioUrl, stream.headers, if (stream.mimeType.orEmpty().contains("webm")) "webm" else "m4a")
    }
}

internal object Pipe {
    init {
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                val builder = okhttp3.Request.Builder().url(request.url())
                    .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
                    .header("User-Agent", AGENT)
                request.headers().forEach { (name, values) ->
                    builder.removeHeader(name)
                    values.forEach { builder.addHeader(name, it) }
                }
                return client.newCall(builder.build()).execute().use {
                    Response(it.code, it.message, it.headers.toMultimap(), it.body?.string(), it.request.url.toString())
                }
            }
        })
    }

    fun resolve(id: String): Source {
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id")
        extractor.fetchPage()
        val stream = extractor.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && !it.content.isNullOrBlank() &&
                (it.format?.mimeType.orEmpty().contains("mp4") || it.format?.mimeType.orEmpty().contains("webm") || it.format?.mimeType.orEmpty().contains("opus"))
        }.maxByOrNull { it.averageBitrate } ?: throw MusicError("No progressive audio")
        return Source(stream.content, PlayerClient.forStreamUrl(stream.content).mediaHeaders(), if (stream.format?.mimeType.orEmpty().contains("mp4")) "m4a" else "webm")
    }
}
