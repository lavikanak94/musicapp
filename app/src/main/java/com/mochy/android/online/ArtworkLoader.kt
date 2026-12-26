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
    private val cache = object : LruCache<String, Bitmap>(28 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    @Volatile
    private var diskDir: File? = null

    fun init(context: Context) {
        if (diskDir == null) {
            diskDir = File(context.cacheDir, "online_artwork").apply { mkdirs() }
        }
    }

    fun getMemoryCached(url: String): Bitmap? = if (url.isBlank()) null else cache.get(url)

    fun cacheSizeBytes(): Long = diskDir?.listFiles()?.sumOf { it.length() } ?: 0L

    fun clearCache() {
        cache.evictAll()
        diskDir?.listFiles()?.forEach { runCatching { it.delete() } }
    }

    suspend fun load(url: String): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = diskFile(url)
            if (file != null && file.exists() && file.length() > 0L) {
                runCatching {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) {
                        cache.put(url, bmp)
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
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                cache.put(url, bmp)
                if (file != null) {
                    runCatching { file.writeBytes(bytes) }
                }
                bmp
            } catch (_: Throwable) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun diskFile(url: String): File? {
        val dir = diskDir ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val name = digest.take(16).joinToString("") { "%02x".format(it) } + ".img"
        return File(dir, name)
    }
}
