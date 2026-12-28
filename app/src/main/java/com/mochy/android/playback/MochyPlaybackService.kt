package com.mochy.android.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.mochy.android.MainActivity
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.StreamHeadersRegistry
import com.mochy.android.online.StreamRecovery
import java.io.IOException

/**
 * Bridge allowing Settings equalizer presets and loudness boost to control the active audio session.
 */
object AudioDspBridge {
    private var equalizer: Equalizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var currentSessionId: Int = 0
    private var eqEnabled: Boolean = false
    private var eqPreset: String = "Flat"
    private var loudnessMb: Int = 0

    val presets: Map<String, ShortArray> = mapOf(
        "Flat" to shortArrayOf(0, 0, 0, 0, 0),
        "Bass Boost" to shortArrayOf(500, 350, 0, -50, -50),
        "Vocal" to shortArrayOf(-150, 100, 400, 250, -100),
        "Treble" to shortArrayOf(-100, 0, 100, 350, 500),
        "Late Night" to shortArrayOf(-200, 100, 200, 0, -150),
    )

    @Synchronized
    fun attachSession(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId <= 0) return
        if (sessionId == currentSessionId) return
        release()
        currentSessionId = sessionId
        runCatching { equalizer = Equalizer(0, sessionId) }
        runCatching { loudness = LoudnessEnhancer(sessionId) }
        apply()
    }

    @Synchronized
    fun update(enabled: Boolean, preset: String, boostMb: Int) {
        eqEnabled = enabled
        eqPreset = preset
        loudnessMb = boostMb.coerceIn(0, 1000)
        apply()
    }

    @Synchronized
    private fun apply() {
        runCatching {
            equalizer?.let { eq ->
                eq.enabled = eqEnabled
                val gains = presets[eqPreset] ?: presets.getValue("Flat")
                val bandRange = eq.bandLevelRange
                val minL = bandRange[0].toInt()
                val maxL = bandRange[1].toInt()
                val numBands = eq.numberOfBands.toInt()
                for (i in 0 until numBands) {
                    val mappedIdx = ((i.toFloat() / (numBands - 1).coerceAtLeast(1)) * (gains.size - 1)).toInt()
                    val target = gains[mappedIdx].toInt().coerceIn(minL, maxL).toShort()
                    eq.setBandLevel(i.toShort(), target)
                }
            }
        }
        runCatching {
            loudness?.let { le ->
                le.setTargetGain(loudnessMb)
                le.enabled = loudnessMb > 0
            }
        }
    }

    @Synchronized
    fun release() {
        runCatching { equalizer?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        loudness = null
        currentSessionId = 0
    }
}

@UnstableApi
private class MochyLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(2) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ex = loadErrorInfo.exception
        val httpCode = (ex as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
            Log.w("Mochy", "[stream-io] fail-fast http=$httpCode err=${ex.javaClass.simpleName}")
            return C.TIME_UNSET
        }
        val delay = StreamRecovery.transientRetryDelayMs(loadErrorInfo.errorCount, maxRetries = 2)
        if (delay < 0L) {
            Log.w("Mochy", "[stream-io] retry exhausted count=${loadErrorInfo.errorCount} err=${ex.javaClass.simpleName}: ${ex.message}")
            return C.TIME_UNSET
        }
        Log.w("Mochy", "[stream-io] retry #${loadErrorInfo.errorCount} in ${delay}ms err=${ex.javaClass.simpleName}: ${ex.message}")
        return delay
    }
}

@UnstableApi
private class PerUrlHeadersDataSourceFactory : DataSource.Factory {
    override fun createDataSource(): DataSource = PerUrlHeadersDataSource()
}

@UnstableApi
private class PerUrlHeadersDataSource : DataSource {
    private var delegate: DefaultHttpDataSource? = null
    private val listeners = mutableListOf<TransferListener>()
    private var baseUri: Uri? = null
    private var httpFactory: DefaultHttpDataSource.Factory? = null
    private var chunkedMode: Boolean = false
    private var activeChunkBytes: Long = CHUNK_BYTES_MOBILE
    private var curPos: Long = 0L
    private var endPos: Long = C.LENGTH_UNSET.toLong()
    private var sliceRemaining: Long = 0L

    companion object {
        private const val CHUNK_BYTES_MOBILE = 512 * 1024L
        private const val CHUNK_BYTES_PROGRESSIVE = 1024 * 1024L
        private const val MAX_CHUNK_RETRIES = 2
    }

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    private fun extractContentRangeTotal(hdrs: Map<String, List<String>>): Long? {
        val contentRange = hdrs.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull().orEmpty()
        return contentRange.substringAfter('/', "").toLongOrNull()?.takeIf { it > 0L }
    }

    private fun extractTotalLength(url: String, hdrs: Map<String, List<String>>): Long {
        val slashTotal = extractContentRangeTotal(hdrs)
        if (slashTotal != null) return slashTotal
        val clen = Regex("""[?&]clen=(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        return clen ?: C.LENGTH_UNSET.toLong()
    }

    private fun openNextChunk(): Boolean {
        try { delegate?.close() } catch (_: Throwable) {}
        delegate = null
        if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) return false
        val factory = httpFactory ?: return false
        val uri = baseUri ?: return false
        val chunkLen = if (endPos != C.LENGTH_UNSET.toLong()) {
            minOf(activeChunkBytes, endPos - curPos)
        } else {
            activeChunkBytes
        }
        if (chunkLen <= 0L) return false
        val ds = factory.createDataSource()
        listeners.forEach { ds.addTransferListener(it) }
        val sliceSpec = DataSpec.Builder()
            .setUri(uri)
            .setPosition(curPos)
            .setLength(chunkLen)
            .build()
        val opened = ds.open(sliceSpec)
        delegate = ds
        if (endPos == C.LENGTH_UNSET.toLong()) {
            val total = extractTotalLength(uri.toString(), ds.responseHeaders)
            if (total > 0L) endPos = total
        }
        // Guard against servers ignoring Range on a mid-stream reopen (only trust Content-Range for curPos > 0).
        if (curPos > 0L && extractContentRangeTotal(ds.responseHeaders) == null) {
            try { ds.close() } catch (_: Throwable) {}
            delegate = null
            throw IOException("Range request ignored on reopen at pos=$curPos")
        }
        sliceRemaining = if (opened != C.LENGTH_UNSET.toLong()) opened else chunkLen
        return true
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val reg = StreamHeadersRegistry.get(url)
        val ua = reg?.userAgent ?: NewPipeStreamResolver.STREAM_UA
        val headers = buildMap<String, String> {
            if (!reg?.origin.isNullOrEmpty()) put("Origin", reg!!.origin)
            if (!reg?.referer.isNullOrEmpty()) put("Referer", reg!!.referer)
        }
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(7_000)
            .setReadTimeoutMs(8_000)
            .setDefaultRequestProperties(headers)
        httpFactory = factory
        baseUri = dataSpec.uri
        curPos = dataSpec.position

        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)
        val isMobileClient = NewPipeStreamResolver.isMobileSliceClient(url)
        activeChunkBytes = if (isMobileClient) CHUNK_BYTES_MOBILE else CHUNK_BYTES_PROGRESSIVE
        chunkedMode = isGoogleVideo

        if (!chunkedMode) {
            val ds = factory.createDataSource()
            listeners.forEach { ds.addTransferListener(it) }
            delegate = ds
            return ds.open(dataSpec)
        }

        val clen = Regex("""[?&]clen=(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        endPos = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.position + dataSpec.length
            clen != null && clen > 0L -> clen
            else -> C.LENGTH_UNSET.toLong()
        }
        if (!openNextChunk()) {
            throw IOException("Failed to open initial stream slice at pos=$curPos")
        }
        // If a non-mobile client returned 200 OK without Content-Range, stay on this open stream without slicing.
        val firstDs = delegate
        if (!isMobileClient && firstDs != null && extractContentRangeTotal(firstDs.responseHeaders) == null) {
            chunkedMode = false
        }
        return if (endPos != C.LENGTH_UNSET.toLong()) {
            (endPos - dataSpec.position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedMode) return delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) return C.RESULT_END_OF_INPUT
        var chunkRetries = 0
        while (true) {
            val ds = delegate ?: try {
                if (!openNextChunk()) {
                    if (endPos != C.LENGTH_UNSET.toLong() && curPos < endPos) {
                        throw IOException("Stream chunk interrupted at $curPos/$endPos")
                    }
                    return C.RESULT_END_OF_INPUT
                }
                delegate!!
            } catch (io: IOException) {
                val httpCode = (io as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
                    throw io
                }
                if (chunkRetries < MAX_CHUNK_RETRIES) {
                    chunkRetries++
                    Log.w("Mochy", "[stream-io] slice reopen retry $chunkRetries/$MAX_CHUNK_RETRIES at $curPos/$endPos err=${io.javaClass.simpleName}")
                    continue
                }
                throw io
            }
            val maxRead = if (sliceRemaining > 0L) minOf(length.toLong(), sliceRemaining).toInt() else length
            val n = try {
                ds.read(buffer, offset, maxRead)
            } catch (io: IOException) {
                val httpCode = (io as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if (httpCode != null && StreamRecovery.shouldFailFastOnHttpStatus(httpCode)) {
                    throw io
                }
                if (chunkRetries < MAX_CHUNK_RETRIES) {
                    chunkRetries++
                    Log.w("Mochy", "[stream-io] slice read retry $chunkRetries/$MAX_CHUNK_RETRIES at $curPos/$endPos err=${io.javaClass.simpleName}")
                    try { delegate?.close() } catch (_: Throwable) {}
                    delegate = null
                    continue
                }
                throw io
            }
            if (n > 0) {
                curPos += n
                if (sliceRemaining > 0L) sliceRemaining -= n
                return n
            }
            try { delegate?.close() } catch (_: Throwable) {}
            delegate = null
            if (endPos != C.LENGTH_UNSET.toLong() && curPos >= endPos) {
                return C.RESULT_END_OF_INPUT
            }
            if (chunkRetries >= MAX_CHUNK_RETRIES && sliceRemaining > 0L) {
                throw IOException("Premature EOF at $curPos/$endPos (sliceRemaining=$sliceRemaining)")
            }
        }
    }

    override fun getUri(): Uri? = delegate?.uri ?: baseUri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()

    override fun close() {
        chunkedMode = false
        sliceRemaining = 0L
        try {
            delegate?.close()
        } finally {
            delegate = null
        }
    }
}

@UnstableApi
class MochyPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val audioSessionListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            Log.i("Mochy", "ExoPlayer audioSessionId changed -> $audioSessionId")
            AudioDspBridge.attachSession(audioSessionId)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val dataSourceFactory = DefaultDataSource.Factory(this, PerUrlHeadersDataSourceFactory())
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 20_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 2_000,
            )
            .build()
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(MochyLoadErrorHandlingPolicy())

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Keep volume locked at 1.0 (matches desktop policy; hardware buttons control output level).
        exo.volume = 1.0f
        exo.addListener(audioSessionListener)
        AudioDspBridge.attachSession(exo.audioSessionId)
        Log.i("Mochy", "ExoPlayer ready audioSessionId=${exo.audioSessionId} volume=1.0")
        player = exo

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        mediaSession = MediaSession.Builder(this, exo)
            .setSessionActivity(openAppIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        player?.removeListener(audioSessionListener)
        AudioDspBridge.release()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        player = null
        super.onDestroy()
    }
}
