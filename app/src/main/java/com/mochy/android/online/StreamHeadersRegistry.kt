package com.mochy.android.online

import java.util.concurrent.ConcurrentHashMap

data class StreamHttpHeaders(
    val userAgent: String,
    val referer: String = "",
    val origin: String = "",
)

/**
 * Maps each resolved stream URL to the exact client User-Agent & headers that minted it
 * so ExoPlayer sends matching headers and avoids YouTube HTTP 403 rejections.
 */
object StreamHeadersRegistry {
    private val byUrl = ConcurrentHashMap<String, StreamHttpHeaders>()

    fun register(url: String, headers: StreamHttpHeaders) {
        if (url.isNotBlank()) {
            // Keep registry bounded so old expiring URLs never accumulate.
            if (byUrl.size > 64) byUrl.clear()
            byUrl[url] = headers
        }
    }

    fun get(url: String): StreamHttpHeaders? = byUrl[url]
}
