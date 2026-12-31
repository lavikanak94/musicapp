package com.mochy.android.lossless

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Public-audio Internet Archive (`archive.org`) $0 FLAC source.
 * Uses `advancedsearch.php` + `metadata/{identifier}` and direct HTTPS download URLs.
 * Skips restricted/stream-only items cleanly.
 */
class InternetArchiveSource(
    private val httpGet: (url: String) -> Pair<Int, String> = ::defaultHttpGet,
) : LosslessAudioSource {
    override val kind: LosslessSourceKind = LosslessSourceKind.INTERNET_ARCHIVE
    override val displayName: String = "Internet Archive (Public Audio)"

    private val metadataCacheLock = Any()
    private val metadataCache = object : LinkedHashMap<String, List<LosslessTrack>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LosslessTrack>>?): Boolean =
            size > 48
    }

    override suspend fun search(query: String, limit: Int): List<LosslessTrack> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val searchUrl = buildSearchUrl(trimmed, rows = limit.coerceIn(1, 30), page = 1)
            val (code, body) = httpGet(searchUrl)
            if (code !in 200..299) {
                Log.w("MochyLossless", "archive search http=$code")
                return@withContext emptyList()
            }
            parseSearchResults(body)
        }

    suspend fun fetchItemFlacTracks(identifier: String): List<LosslessTrack> =
        withContext(Dispatchers.IO) {
            val id = identifier.trim()
            if (id.isEmpty()) return@withContext emptyList()
            synchronized(metadataCacheLock) {
                metadataCache[id]?.let { return@withContext it }
            }
            val url = "$BASE_URL/metadata/${encodePathSegment(id)}"
            val (code, body) = httpGet(url)
            if (code !in 200..299) {
                Log.w("MochyLossless", "archive metadata http=$code id=$id")
                return@withContext emptyList()
            }
            val tracks = parseItemMetadata(id, body)
            if (tracks.isNotEmpty()) {
                synchronized(metadataCacheLock) {
                    metadataCache[id] = tracks
                }
            }
            tracks
        }

    override suspend fun resolveStream(track: LosslessTrack): LosslessStream? {
        if (track.streamUrl.startsWith("https://archive.org/download/")) {
            return LosslessStream(
                url = track.streamUrl,
                mimeType = track.mimeType.ifBlank { "audio/flac" },
                bitDepth = track.bitDepth,
                sampleRateHz = track.sampleRateHz,
                channelCount = track.channelCount,
                bitrateBps = track.bitrateBps,
                durationMs = track.durationMs,
                sourceKind = LosslessSourceKind.INTERNET_ARCHIVE,
                sourceId = track.sourceId,
            )
        }
        val identifier = track.sourceId.substringBefore('/')
        val files = fetchItemFlacTracks(identifier)
        val chosen = files.firstOrNull { it.sourceId == track.sourceId } ?: files.firstOrNull() ?: return null
        return LosslessStream(
            url = chosen.streamUrl,
            mimeType = chosen.mimeType.ifBlank { "audio/flac" },
            bitDepth = chosen.bitDepth,
            sampleRateHz = chosen.sampleRateHz,
            channelCount = chosen.channelCount,
            bitrateBps = chosen.bitrateBps,
            durationMs = chosen.durationMs,
            sourceKind = LosslessSourceKind.INTERNET_ARCHIVE,
            sourceId = chosen.sourceId,
        )
    }

    companion object {
        const val BASE_URL = "https://archive.org"

        fun buildSearchUrl(query: String, rows: Int = 30, page: Int = 1): String {
            val sanitized = query.replace("\"", " ").trim()
            val q = "mediatype:audio AND format:FLAC AND ($sanitized)"
            val enc = { s: String -> URLEncoder.encode(s, StandardCharsets.UTF_8.name()) }
            return "$BASE_URL/advancedsearch.php?q=${enc(q)}" +
                "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=date&fl[]=year&fl[]=collection" +
                "&rows=${rows.coerceIn(1, 30)}&page=${page.coerceAtLeast(1)}&output=json"
        }

        /** RFC-3986 safe path-segment encoding (spaces -> `%20`, preserves `/` boundaries separately). */
        fun encodePathSegment(segment: String): String =
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name())
                .replace("+", "%20")
                .replace("%2F", "/")
                .replace("%2f", "/")

        fun buildDownloadUrl(identifier: String, filename: String): String {
            val safeId = encodePathSegment(identifier.trim())
            val safeFile = filename.trimStart('/')
                .split('/')
                .joinToString("/") { part ->
                    URLEncoder.encode(part, StandardCharsets.UTF_8.name()).replace("+", "%20")
                }
            return "$BASE_URL/download/$safeId/$safeFile"
        }

        fun parseSearchResults(jsonBody: String): List<LosslessTrack> {
            val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return emptyList()
            val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
            return buildList {
                for (i in 0 until docs.length()) {
                    val d = docs.optJSONObject(i) ?: continue
                    val id = d.optString("identifier").trim()
                    if (id.isEmpty()) continue
                    if (isRestrictedDoc(d)) continue
                    val title = readStringOrFirst(d, "title").ifBlank { id }
                    val creator = readStringOrFirst(d, "creator").ifBlank { "Internet Archive" }
                    val year = d.optInt("year", 0).takeIf { it > 0 }
                        ?: Regex("""\b(19|20)\d{2}\b""").find(readStringOrFirst(d, "date"))?.value?.toIntOrNull()
                        ?: 0
                    add(
                        LosslessTrack(
                            sourceKind = LosslessSourceKind.INTERNET_ARCHIVE,
                            sourceId = id,
                            title = title,
                            artist = creator,
                            album = "Internet Archive",
                            mimeType = "audio/flac",
                            year = year,
                            artUrl = "$BASE_URL/services/img/${encodePathSegment(id)}",
                            streamUrl = "",
                        ),
                    )
                }
            }
        }

        /**
         * Parses `/metadata/{identifier}` JSON, returning downloadable `.flac` tracks first
         * and rejecting restricted/dark items entirely.
         */
        fun parseItemMetadata(identifier: String, jsonBody: String): List<LosslessTrack> {
            val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return emptyList()
            if (root.optBoolean("is_dark", false)) return emptyList()
            val meta = root.optJSONObject("metadata")
            if (meta != null && isRestrictedMeta(meta)) return emptyList()
            val itemTitle = meta?.let { readStringOrFirst(it, "title") }.orEmpty().ifBlank { identifier }
            val itemCreator = meta?.let { readStringOrFirst(it, "creator") }.orEmpty().ifBlank { "Internet Archive" }
            val itemYear = meta?.let { m ->
                m.optInt("year", 0).takeIf { it > 0 }
                    ?: Regex("""\b(19|20)\d{2}\b""").find(readStringOrFirst(m, "date"))?.value?.toIntOrNull()
            } ?: 0

            val files = root.optJSONArray("files") ?: return emptyList()
            val flacTracks = mutableListOf<LosslessTrack>()
            val artUrl = "$BASE_URL/services/img/${encodePathSegment(identifier)}"

            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name").trim()
                if (name.isEmpty()) continue
                if (f.optString("private").equals("true", ignoreCase = true)) continue
                val format = f.optString("format").lowercase(Locale.US)
                val lowerName = name.lowercase(Locale.US)
                val isFlac = lowerName.endsWith(".flac") || format.contains("flac")
                if (!isFlac) continue

                val fileTitle = f.optString("title").trim().ifBlank {
                    name.substringAfterLast('/').substringBeforeLast('.')
                        .replace('_', ' ')
                        .trim()
                }
                val artist = f.optString("artist").trim().ifBlank {
                    f.optString("creator").trim().ifBlank { itemCreator }
                }
                val album = f.optString("album").trim().ifBlank { itemTitle }
                val durationMs = parseDurationMs(f.optString("length"))
                val sizeBytes = f.optString("size").toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val dlUrl = buildDownloadUrl(identifier, name)
                flacTracks += LosslessTrack(
                    sourceKind = LosslessSourceKind.INTERNET_ARCHIVE,
                    sourceId = "$identifier/$name",
                    title = fileTitle,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    mimeType = "audio/flac",
                    sizeBytes = sizeBytes,
                    year = itemYear,
                    artUrl = artUrl,
                    streamUrl = dlUrl,
                )
            }
            return flacTracks.sortedBy { it.sourceId.lowercase(Locale.US) }
        }

        internal fun parseDurationMs(raw: String): Long {
            val s = raw.trim()
            if (s.isEmpty()) return 0L
            s.toDoubleOrNull()?.let { sec ->
                if (sec > 0.0) return (sec * 1000.0).toLong()
            }
            val parts = s.split(':').mapNotNull { it.toLongOrNull() }
            return when (parts.size) {
                2 -> (parts[0] * 60L + parts[1]) * 1000L
                3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
                else -> 0L
            }
        }

        private fun isRestrictedDoc(doc: JSONObject): Boolean {
            val collections = buildList {
                val raw = doc.opt("collection")
                when (raw) {
                    is String -> add(raw.lowercase(Locale.US))
                    is org.json.JSONArray -> for (i in 0 until raw.length()) {
                        add(raw.optString(i).lowercase(Locale.US))
                    }
                }
            }
            return collections.any { it.contains("inlibrary") || it.contains("printdisabled") || it.contains("restricted") }
        }

        private fun isRestrictedMeta(meta: JSONObject): Boolean {
            if (meta.optString("access-restricted-item").equals("true", ignoreCase = true)) return true
            if (meta.optString("access_restricted").equals("true", ignoreCase = true)) return true
            val rawCol = meta.opt("collection")
            val cols = when (rawCol) {
                is String -> listOf(rawCol.lowercase(Locale.US))
                is org.json.JSONArray -> (0 until rawCol.length()).map { rawCol.optString(it).lowercase(Locale.US) }
                else -> emptyList()
            }
            return cols.any { it.contains("inlibrary") || it.contains("printdisabled") || it.contains("access_restricted") }
        }

        private fun readStringOrFirst(obj: JSONObject, key: String): String = when (val v = obj.opt(key)) {
            is String -> v.trim()
            is org.json.JSONArray -> v.optString(0).trim()
            else -> ""
        }

        private fun defaultHttpGet(url: String): Pair<Int, String> = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "MochyAndroid/1.0")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                code to body
            } finally {
                conn.disconnect()
            }
        }.getOrElse { -1 to "" }
    }
}
