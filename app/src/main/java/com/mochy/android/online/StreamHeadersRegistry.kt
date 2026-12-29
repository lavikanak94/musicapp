package com.mochy.android.online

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
    private val byUrl = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, StreamHttpHeaders>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamHttpHeaders>?): Boolean = size > 96
        },
    )

    fun register(url: String, headers: StreamHttpHeaders) {
        if (url.isNotBlank()) {
            byUrl[url] = headers
        }
    }

    fun get(url: String): StreamHttpHeaders? = byUrl[url]
}
