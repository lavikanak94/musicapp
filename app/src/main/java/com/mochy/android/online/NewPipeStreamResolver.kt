package com.mochy.android.online

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object NewPipeStreamResolver {
    private const val TAG = "Mochy"
    const val STREAM_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    @Volatile
    private var initialized = false

    @Synchronized
    private fun ensureInit() {
        if (initialized) return
        NewPipe.init(SimpleHttpDownloader(), Localization.DEFAULT)
        initialized = true
    }

    /**
     * Resolves an ordered list of verified audio-only stream candidates that pass a past-1MB Range probe
     * (so ExoPlayer won't hit HTTP 403 mid-song and can retry the next candidate if one expires).
     */
    suspend fun resolveAudioStreams(videoId: String): List<ResolvedStream> = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext emptyList()
        val verified = mutableListOf<ResolvedStream>()
        try {
            ensureInit()
            val url = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()
            val durMs = extractor.length.coerceAtLeast(0L) * 1000L
            val audioStreams: List<AudioStream> = extractor.audioStreams
                .filter { it.content.isNotBlank() && it.isUrl }
            if (audioStreams.isEmpty()) {
                Log.w(TAG, "[NewPipe] no audio streams for vid=$videoId")
                return@withContext emptyList()
            }

            // Rank Opus/WebM and high-bitrate M4A AAC first.
            val ordered = audioStreams.sortedByDescending { it.averageBitrate }
            val probeHeaders = StreamHttpHeaders(
                userAgent = STREAM_UA,
                referer = "https://www.youtube.com/",
                origin = "https://www.youtube.com",
            )
            for (stream in ordered) {
                val mime = stream.format?.mimeType.orEmpty().ifEmpty { "audio/webm" }
                val candidateUrl = stream.content
                val code = probeRangeCode(candidateUrl, probeHeaders)
                if (code == 206 || code == 200 || code == 416) {
                    StreamHeadersRegistry.register(candidateUrl, probeHeaders)
                    val bps = (stream.averageBitrate.coerceAtLeast(0)) * 1000
                    Log.i(TAG, "[NewPipe] VERIFIED vid=$videoId mime=$mime kbps=${stream.averageBitrate} probe=$code")
                    verified += ResolvedStream(
                        url = candidateUrl,
                        mimeType = mime,
                        bitrateBps = bps,
                        userAgent = STREAM_UA,
                        durationMs = durMs,
                    )
                    // Collect up to 3 verified backups (covers Opus + AAC fallback).
                    if (verified.size >= 3) break
                } else {
                    Log.w(TAG, "[NewPipe] rejected vid=$videoId mime=$mime kbps=${stream.averageBitrate} probe=$code")
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "[NewPipe] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
        }
        verified
    }

    suspend fun resolveAudioStream(videoId: String): ResolvedStream? = resolveAudioStreams(videoId).firstOrNull()

    fun probeRangeCode(urlStr: String, headers: StreamHttpHeaders): Int {
        fun singleProbe(range: String): Int {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_500
                    readTimeout = 4_500
                    setRequestProperty("User-Agent", headers.userAgent)
                    if (headers.origin.isNotEmpty()) setRequestProperty("Origin", headers.origin)
                    if (headers.referer.isNotEmpty()) setRequestProperty("Referer", headers.referer)
                    setRequestProperty("Range", range)
                }
                conn.responseCode
            } catch (_: Throwable) {
                -1
            } finally {
                conn?.disconnect()
            }
        }
        val head = singleProbe("bytes=0-2047")
        if (head != 206 && head != 200) return head
        return singleProbe("bytes=1048576-1052671")
    }

    private class SimpleHttpDownloader : Downloader() {
        @Throws(IOException::class)
        override fun execute(request: Request): Response {
            val conn = (URL(request.url()).openConnection() as HttpURLConnection).apply {
                requestMethod = request.httpMethod()
                connectTimeout = 12_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", STREAM_UA)
                for ((k, values) in request.headers()) {
                    if (values.isNotEmpty()) setRequestProperty(k, values.joinToString(", "))
                }
                val body = request.dataToSend()
                if (body != null && body.isNotEmpty()) {
                    doOutput = true
                    outputStream.use { it.write(body) }
                }
            }
            return try {
                val code = conn.responseCode
                val msg = conn.responseMessage.orEmpty()
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val respBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val headers = conn.headerFields.filterKeys { it != null }.mapKeys { it.key }
                Response(code, msg, headers, respBody, conn.url.toString())
            } finally {
                conn.disconnect()
            }
        }
    }
}
