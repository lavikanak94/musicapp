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

    suspend fun resolveAudioStream(videoId: String): ResolvedStream? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        try {
            ensureInit()
            val url = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()
            val audioStreams: List<AudioStream> = extractor.audioStreams
                .filter { it.content.isNotBlank() && it.isUrl }
            if (audioStreams.isEmpty()) {
                Log.w(TAG, "[NewPipe] no audio streams for vid=$videoId")
                return@withContext null
            }

            // Pick highest-bitrate audio-only stream (preferring Opus/WebM or M4A AAC).
            val ordered = audioStreams.sortedByDescending { it.averageBitrate }
            for (stream in ordered) {
                val mime = stream.format?.mimeType.orEmpty().ifEmpty { "audio/webm" }
                val candidateUrl = stream.content
                // Quick Range check past 1 MB ensures YouTube won't 403 mid-song!
                if (probeRangePastOneMb(candidateUrl)) {
                    val bps = (stream.averageBitrate.coerceAtLeast(0)) * 1000
                    val durMs = extractor.length.coerceAtLeast(0L) * 1000L
                    Log.i(TAG, "[NewPipe] OK vid=$videoId mime=$mime kbps=${stream.averageBitrate} durMs=$durMs")
                    return@withContext ResolvedStream(
                        url = candidateUrl,
                        mimeType = mime,
                        bitrateBps = bps,
                        userAgent = STREAM_UA,
                        durationMs = durMs,
                    )
                }
            }
            Log.w(TAG, "[NewPipe] all ${ordered.size} streams failed past-1MB probe for vid=$videoId")
            // Return best candidate anyway if range probe was merely flaky/short track
            val top = ordered.first()
            ResolvedStream(
                url = top.content,
                mimeType = top.format?.mimeType.orEmpty().ifEmpty { "audio/webm" },
                bitrateBps = (top.averageBitrate.coerceAtLeast(0)) * 1000,
                userAgent = STREAM_UA,
                durationMs = extractor.length.coerceAtLeast(0L) * 1000L,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "[NewPipe] failed vid=$videoId err=${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun probeRangePastOneMb(urlStr: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", STREAM_UA)
                setRequestProperty("Range", "bytes=1048576-1052671")
            }
            val code = conn.responseCode
            code == 206 || code == 200 || code == 416 // 416 = track smaller than 1 MB (OK)
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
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
