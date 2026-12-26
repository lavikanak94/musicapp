package com.mochy.android.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.mochy.android.MainActivity
import com.mochy.android.online.NewPipeStreamResolver
import com.mochy.android.online.StreamHeadersRegistry

/**
 * Lightweight bridge allowing Settings DSP Lab (Equalizer presets & Loudness boost)
 * to control the active ExoPlayer audio session without binding hacks.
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

    fun attachSession(sessionId: Int) {
        if (sessionId <= 0 || sessionId == currentSessionId) return
        release()
        currentSessionId = sessionId
        runCatching { equalizer = Equalizer(0, sessionId) }
        runCatching { loudness = LoudnessEnhancer(sessionId) }
        apply()
    }

    fun update(enabled: Boolean, preset: String, boostMb: Int) {
        eqEnabled = enabled
        eqPreset = preset
        loudnessMb = boostMb.coerceIn(0, 1000)
        apply()
    }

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
                le.setTargetGain(if (eqEnabled) loudnessMb else 0)
                le.enabled = eqEnabled && loudnessMb > 0
            }
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        loudness = null
        currentSessionId = 0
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

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val reg = StreamHeadersRegistry.get(url)
        val ua = reg?.userAgent ?: NewPipeStreamResolver.STREAM_UA
        val headers = buildMap<String, String> {
            if (!reg?.origin.isNullOrEmpty()) put("Origin", reg!!.origin)
            if (!reg?.referer.isNullOrEmpty()) put("Referer", reg!!.referer)
        }
        val ds = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)
            .createDataSource()
        listeners.forEach { ds.addTransferListener(it) }
        delegate = ds
        return ds.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = delegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()

    override fun close() {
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

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val dataSourceFactory = DefaultDataSource.Factory(this, PerUrlHeadersDataSourceFactory())

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Keep volume locked at 1.0 (matches desktop policy; hardware buttons control output level).
        exo.volume = 1.0f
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
