package com.mochy.android.online

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object ArtworkLoader {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    @Volatile
    private var diskDir: File? = null

    fun init(context: Context) {
        if (diskDir == null) {
            diskDir = File(context.cacheDir, "online_artwork").apply { mkdirs() }
        }
    }

    private fun cacheKey(url: String, maxDimPx: Int): String = "$maxDimPx|$url"

    fun getMemoryCached(url: String, maxDimPx: Int = 544): Bitmap? {
        if (url.isBlank()) return null
        return cache.get(cacheKey(url, maxDimPx))
            ?: if (maxDimPx < 544) cache.get(cacheKey(url, 544)) else null
    }

    fun cacheSizeBytes(): Long = diskDir?.listFiles()?.sumOf { it.length() } ?: 0L

    fun clearCache() {
        cache.evictAll()
        diskDir?.listFiles()?.forEach { runCatching { it.delete() } }
    }

    suspend fun load(url: String, maxDimPx: Int = 544): Bitmap? {
        if (url.isBlank()) return null
        getMemoryCached(url, maxDimPx)?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = diskFile(url)
            if (file != null && file.exists() && file.length() > 0L) {
                runCatching {
                    val bmp = decodeDownscaled(file.readBytes(), maxDimPx)
                    if (bmp != null) {
                        cache.put(cacheKey(url, maxDimPx), bmp)
                        return@withContext bmp
                    }
                }
            }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4_500
                    readTimeout = 5_000
                }
                if (conn.responseCode !in 200..299) return@withContext null
                val bytes = conn.inputStream.use { it.readBytes() }
                if (file != null) {
                    runCatching { file.writeBytes(bytes) }
                }
                val bmp = decodeDownscaled(bytes, maxDimPx) ?: return@withContext null
                cache.put(cacheKey(url, maxDimPx), bmp)
                bmp
            } catch (_: Throwable) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun decodeDownscaled(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxSide > 0 && maxSide / sample > maxDimPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun diskFile(url: String): File? {
        val dir = diskDir ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val name = digest.take(16).joinToString("") { "%02x".format(it) } + ".img"
        return File(dir, name)
    }
}
