package com.mochy.android.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

data class MixerAttributeCandidate(
    val sampleRateHz: Int,
    val encoding: Int,
    val channelMask: Int,
    val mixerBehavior: Int,
)

/**
 * Pure matcher + guarded Android 14+ (API 34+) helper for bit-perfect USB DAC mixer output.
 */
object UsbDacMixerHelper {
    const val BEHAVIOR_BIT_PERFECT = 1 // Matches AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT

    /**
     * Selects the best bit-perfect mixer candidate matching [targetSampleRateHz] and preferring
     * matching [targetBitDepth] (or highest PCM precision available).
     */
    fun selectBitPerfectMixerAttributes(
        candidates: List<MixerAttributeCandidate>,
        targetSampleRateHz: Int,
        targetBitDepth: Int,
        targetChannelMask: Int = AudioFormat.CHANNEL_OUT_STEREO,
    ): MixerAttributeCandidate? {
        if (targetSampleRateHz <= 0 || candidates.isEmpty()) return null
        val bitPerfect = candidates.filter {
            it.mixerBehavior == BEHAVIOR_BIT_PERFECT &&
                it.sampleRateHz == targetSampleRateHz &&
                (it.channelMask == targetChannelMask || targetChannelMask == 0)
        }
        if (bitPerfect.isEmpty()) return null
        val preferredEncoding = when (targetBitDepth) {
            16 -> AudioFormat.ENCODING_PCM_16BIT
            24 -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            32 -> AudioFormat.ENCODING_PCM_32BIT
            else -> 0
        }
        return bitPerfect.firstOrNull { preferredEncoding != 0 && it.encoding == preferredEncoding }
            ?: bitPerfect.maxByOrNull { encodingRank(it.encoding) }
    }

    private fun encodingRank(enc: Int): Int = when (enc) {
        AudioFormat.ENCODING_PCM_32BIT -> 4
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        AudioFormat.ENCODING_PCM_FLOAT -> 2
        AudioFormat.ENCODING_PCM_16BIT -> 1
        else -> 0
    }

    /**
     * Applies bit-perfect mixer attributes on Android 14+ (API 34+) when a USB DAC is attached
     * and supports the track's sample rate. Safely no-ops on older Android versions.
     */
    fun applyIfSupported(context: Context, sampleRateHz: Int, bitDepth: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || sampleRateHz <= 0) {
            return false
        }
        return Api34UsbDacBridge.apply(context, sampleRateHz, bitDepth)
    }

    fun clearIfSupported(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Api34UsbDacBridge.clear(context)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private object Api34UsbDacBridge {
        private val mediaAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        fun apply(context: Context, sampleRateHz: Int, bitDepth: Int): Boolean {
            val am = context.getSystemService(AudioManager::class.java) ?: return false
            val usbDevices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            for (dev in usbDevices) {
                val supported = runCatching { am.getSupportedMixerAttributes(dev) }.getOrNull() ?: continue
                val mapped = supported.map { attr ->
                    MixerAttributeCandidate(
                        sampleRateHz = attr.format.sampleRate,
                        encoding = attr.format.encoding,
                        channelMask = attr.format.channelMask,
                        mixerBehavior = attr.mixerBehavior,
                    )
                }
                val chosen = selectBitPerfectMixerAttributes(mapped, sampleRateHz, bitDepth) ?: continue
                val exact = supported.firstOrNull {
                    it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                        it.format.sampleRate == chosen.sampleRateHz &&
                        it.format.encoding == chosen.encoding &&
                        it.format.channelMask == chosen.channelMask
                } ?: continue
                val ok = runCatching { am.setPreferredMixerAttributes(mediaAttrs, dev, exact) }.getOrDefault(false)
                if (ok) {
                    Log.i("Mochy", "USB DAC bit-perfect active sr=${chosen.sampleRateHz} enc=${chosen.encoding}")
                    return true
                }
            }
            return false
        }

        fun clear(context: Context) {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                .forEach { dev ->
                    runCatching { am.clearPreferredMixerAttributes(mediaAttrs, dev) }
                }
        }
    }
}
