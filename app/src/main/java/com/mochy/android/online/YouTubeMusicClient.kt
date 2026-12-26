package com.mochy.android.online

import com.mochy.android.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class OnlinePlaylist(
    val playlistId: String,
    val title: String,
    val subtitle: String,
    val artUrl: String = "",
)

data class OnlineShelf(
    val title: String,
    val tracks: List<Track> = emptyList(),
    val playlists: List<OnlinePlaylist> = emptyList(),
)

data class ResolvedStream(
    val url: String,
    val mimeType: String,
    val bitrateBps: Int,
    val userAgent: String,
    val durationMs: Long = 0L,
)

data class AccountInfo(
    val signedIn: Boolean,
    val name: String = "",
    val handle: String = "",
)

object YouTubeMusicClient {
    private const val ORIGIN = "https://music.youtube.com"
    private const val WEB_REMIX_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val ANDROID_PLAYER_UA = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    private const val IOS_PLAYER_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)"
    private const val TIMEOUT_MS = 10_000

    suspend fun fetchAccountMenu(authHeaders: Map<String, String>): AccountInfo = withContext(Dispatchers.IO) {
        if (authHeaders.isEmpty()) return@withContext AccountInfo(false)
        val body = postJson("$ORIGIN/youtubei/v1/account/account_menu?prettyPrint=false", webRemixPayload(), authHeaders)
            ?: return@withContext AccountInfo(false)
        parseAccountMenu(body)
    }

    suspend fun fetchLibraryPlaylists(authHeaders: Map<String, String>): List<OnlinePlaylist> = withContext(Dispatchers.IO) {
        if (authHeaders.isEmpty()) return@withContext emptyList()
        val firstBody = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_liked_playlists")),
            authHeaders,
        )
        val first = firstBody?.let(::parseLibraryPlaylists).orEmpty()
        if (first.isNotEmpty()) return@withContext first

        val landingBody = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_library_landing")),
            authHeaders,
        )
        landingBody?.let(::parseLibraryPlaylists).orEmpty()
    }

    suspend fun fetchHomeShelves(authHeaders: Map<String, String>): List<OnlineShelf> = withContext(Dispatchers.IO) {
        val body = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_home")),
            authHeaders,
        ) ?: return@withContext emptyList()
        parseHomeShelves(body)
    }

    suspend fun searchSongs(query: String, authHeaders: Map<String, String>): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        // First query with Songs filter params discovered dynamically, or general search
        val generalBody = postJson(
            "$ORIGIN/youtubei/v1/search?prettyPrint=false",
            webRemixPayload(mapOf("query" to trimmed)),
            authHeaders,
        ) ?: return@withContext emptyList()
        val tracks = parseSearchSongs(generalBody)
        if (tracks.isNotEmpty()) return@withContext tracks
        emptyList()
    }

    suspend fun fetchPlaylistTracks(playlistId: String, authHeaders: Map<String, String>): List<Track> =
        withContext(Dispatchers.IO) {
            val bid = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
            val body = postJson(
                "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
                webRemixPayload(mapOf("browseId" to bid)),
                authHeaders,
            ) ?: return@withContext emptyList()
            parsePlaylistTracks(body)
        }

    // Audio stream resolution stays anonymous (zero cookies, zero DRM/PO-token bypass).
    suspend fun resolveAudioStream(videoId: String): ResolvedStream? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null

        val androidBody = JSONObject().apply {
            put("videoId", videoId)
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "ANDROID")
                        .put("clientVersion", "20.10.38")
                        .put("androidSdkVersion", 34)
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
        }.toString()
        postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", androidBody, emptyMap(), ANDROID_PLAYER_UA)
            ?.let { parseDirectAudioStream(it, ANDROID_PLAYER_UA) }
            ?.let { return@withContext it }

        val iosBody = JSONObject().apply {
            put("videoId", videoId)
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "IOS")
                        .put("clientVersion", "20.10.4")
                        .put("deviceModel", "iPhone16,2")
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
        }.toString()
        postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", iosBody, emptyMap(), IOS_PLAYER_UA)
            ?.let { parseDirectAudioStream(it, IOS_PLAYER_UA) }
    }

    // ---- Pure parsers (unit-tested) ----

    fun parseAccountMenu(json: String): AccountInfo {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return AccountInfo(false)
        val hdr = findFirstObject(root, "activeAccountHeaderRenderer") ?: return AccountInfo(false)
        val name = joinRuns(hdr.optJSONObject("accountName"))
        val handle = joinRuns(hdr.optJSONObject("channelHandle"))
        return AccountInfo(signedIn = true, name = name, handle = handle)
    }

    fun parseLibraryPlaylists(json: String): List<OnlinePlaylist> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<OnlinePlaylist>()
        val seen = mutableSetOf<String>()

        fun addPlaylist(browseId: String, watchPid: String, title: String, subtitle: String, artUrl: String) {
            if (browseId.startsWith("MPREb_") || browseId.startsWith("UC")) return
            var pid = watchPid.trim()
            if (pid.isEmpty() && (browseId.startsWith("VL") || browseId.startsWith("PL") ||
                    browseId.startsWith("OLAK") || browseId.startsWith("RD"))
            ) {
                pid = browseId.trim()
            }
            if (pid.startsWith("VL")) pid = pid.removePrefix("VL")
            if (pid.isEmpty() || title.isBlank() || !seen.add(pid)) return
            out += OnlinePlaylist(playlistId = pid, title = title.trim(), subtitle = subtitle.trim(), artUrl = artUrl)
        }

        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> {
                    for (pair in listOf(
                        "gridRenderer" to "items",
                        "musicShelfRenderer" to "contents",
                        "musicCarouselShelfRenderer" to "contents",
                    )) {
                        val container = value.optJSONObject(pair.first) ?: continue
                        val arr = container.optJSONArray(pair.second) ?: continue
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            item.optJSONObject("musicTwoRowItemRenderer")?.let { tr ->
                                val nav = tr.optJSONObject("navigationEndpoint")
                                addPlaylist(
                                    browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty(),
                                    watchPid = nav?.optJSONObject("watchEndpoint")?.optString("playlistId").orEmpty(),
                                    title = joinRuns(tr.optJSONObject("title")),
                                    subtitle = joinRuns(tr.optJSONObject("subtitle")),
                                    artUrl = extractThumb(tr.optJSONObject("thumbnailRenderer")),
                                )
                            }
                            item.optJSONObject("musicResponsiveListItemRenderer")?.let { resp ->
                                val nav = resp.optJSONObject("navigationEndpoint")
                                addPlaylist(
                                    browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty(),
                                    watchPid = nav?.optJSONObject("watchEndpoint")?.optString("playlistId").orEmpty(),
                                    title = flexText(resp, 0),
                                    subtitle = flexText(resp, 1),
                                    artUrl = extractThumb(resp.optJSONObject("thumbnail")),
                                )
                            }
                        }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()))
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
            }
        }
        walk(root)
        return out
    }

    fun parseHomeShelves(json: String): List<OnlineShelf> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val shelves = mutableListOf<OnlineShelf>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val car = value.optJSONObject("musicCarouselShelfRenderer")
                    if (car != null) {
                        val headerTitle = joinRuns(
                            car.optJSONObject("header")
                                ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                                ?.optJSONObject("title"),
                        )
                        val tracks = mutableListOf<Track>()
                        val playlists = mutableListOf<OnlinePlaylist>()
                        val contents = car.optJSONArray("contents") ?: JSONArray()
                        for (i in 0 until contents.length()) {
                            val item = contents.optJSONObject(i) ?: continue
                            item.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
                                trackFromResponsive(r)?.let { tracks += it }
                            }
                            item.optJSONObject("musicTwoRowItemRenderer")?.let { tr ->
                                val nav = tr.optJSONObject("navigationEndpoint")
                                val vid = nav?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
                                val bid = nav?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                                val title = joinRuns(tr.optJSONObject("title"))
                                val sub = joinRuns(tr.optJSONObject("subtitle"))
                                val art = extractThumb(tr.optJSONObject("thumbnailRenderer"))
                                if (vid.isNotEmpty() && title.isNotEmpty()) {
                                    tracks += Track(
                                        id = vid.hashCode().toLong(),
                                        uriString = "",
                                        title = title,
                                        artist = sub.substringBefore(" • ").ifEmpty { "YouTube Music" },
                                        album = "",
                                        durationMs = 0L,
                                        mimeType = "audio/webm",
                                        sizeBytes = 0L,
                                        ytVideoId = vid,
                                        artUrl = art,
                                        isOnline = true,
                                    )
                                } else if ((bid.startsWith("VL") || bid.startsWith("PL") || bid.startsWith("RD")) && title.isNotEmpty()) {
                                    playlists += OnlinePlaylist(bid.removePrefix("VL"), title, sub, art)
                                }
                            }
                        }
                        if (tracks.isNotEmpty() || playlists.isNotEmpty()) {
                            shelves += OnlineShelf(headerTitle.ifEmpty { "Recommended" }, tracks, playlists)
                        }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()))
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
            }
        }
        walk(root)
        return shelves
    }

    fun parseSearchSongs(json: String): List<Track> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val r = value.optJSONObject("musicResponsiveListItemRenderer")
                    if (r != null) {
                        val t = trackFromResponsive(r)
                        if (t != null && seen.add(t.ytVideoId)) out += t
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()))
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
            }
        }
        walk(root)
        return out
    }

    fun parsePlaylistTracks(json: String): List<Track> = parseSearchSongs(json)

    fun parseDirectAudioStream(json: String, userAgent: String): ResolvedStream? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status != "OK") return null
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return null
        val durationMs = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L

        var best: ResolvedStream? = null
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("audio/")) continue
            val url = f.optString("url")
            if (url.isEmpty()) continue
            val bitrate = f.optInt("bitrate", 0)
            if (best == null || bitrate > best.bitrateBps) {
                best = ResolvedStream(
                    url = url,
                    mimeType = mime.substringBefore(';'),
                    bitrateBps = bitrate,
                    userAgent = userAgent,
                    durationMs = durationMs,
                )
            }
        }
        return best
    }

    private fun trackFromResponsive(r: JSONObject): Track? {
        val vid = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifEmpty {
                r.optJSONObject("overlay")
                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("musicPlayButtonRenderer")
                    ?.optJSONObject("playNavigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId")
                    .orEmpty()
            }
        if (vid.isEmpty()) return null
        val title = flexText(r, 0)
        if (title.isEmpty()) return null
        val meta = flexText(r, 1)
        val parts = meta.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
        val durationMs = parts.lastOrNull()?.let(::parseDurationMs) ?: 0L
        val nonDur = parts.filterNot { parseDurationMs(it) > 0L || it.equals("Song", ignoreCase = true) || it.equals("Video", ignoreCase = true) }
        val artist = nonDur.firstOrNull().orEmpty().ifEmpty { "YouTube Music" }
        val album = nonDur.getOrNull(1).orEmpty()
        val art = extractThumb(r.optJSONObject("thumbnail"))
        return Track(
            id = vid.hashCode().toLong(),
            uriString = "",
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            mimeType = "audio/webm",
            sizeBytes = 0L,
            ytVideoId = vid,
            artUrl = art,
            isOnline = true,
        )
    }

    private fun parseDurationMs(text: String): Long {
        val m = Regex("""^(\d{1,2}:)?(\d{1,2}):(\d{2})$""").matchEntire(text.trim()) ?: return 0L
        val hours = m.groupValues[1].removeSuffix(":").toLongOrNull() ?: 0L
        val mins = m.groupValues[2].toLongOrNull() ?: 0L
        val secs = m.groupValues[3].toLongOrNull() ?: 0L
        return (hours * 3600L + mins * 60L + secs) * 1000L
    }

    private fun webRemixPayload(extra: Map<String, String> = emptyMap()): String {
        val client = JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", "1.20251201.01.00")
            .put("hl", "en")
            .put("gl", "US")
        val root = JSONObject().put("context", JSONObject().put("client", client))
        for ((k, v) in extra) root.put(k, v)
        return root.toString()
    }

    private fun postJson(
        urlStr: String,
        body: String,
        extraHeaders: Map<String, String>,
        userAgent: String = WEB_REMIX_UA,
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", userAgent)
                if (urlStr.contains("music.youtube.com")) {
                    setRequestProperty("Origin", ORIGIN)
                    setRequestProperty("Referer", "$ORIGIN/")
                    setRequestProperty("X-Origin", ORIGIN)
                }
                for ((k, v) in extraHeaders) setRequestProperty(k, v)
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun findFirstObject(value: Any?, key: String): JSONObject? {
        when (value) {
            is JSONObject -> {
                value.optJSONObject(key)?.let { return it }
                val keys = value.keys()
                while (keys.hasNext()) findFirstObject(value.opt(keys.next()), key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until value.length()) findFirstObject(value.opt(i), key)?.let { return it }
        }
        return null
    }

    private fun joinRuns(obj: JSONObject?): String {
        if (obj == null) return ""
        obj.optString("simpleText").takeIf { it.isNotEmpty() }?.let { return it.trim() }
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }.trim()
    }

    private fun flexText(r: JSONObject, idx: Int): String {
        val cols = r.optJSONArray("flexColumns") ?: return ""
        return joinRuns(
            cols.optJSONObject(idx)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text"),
        )
    }

    private fun extractThumb(obj: JSONObject?): String {
        if (obj == null) return ""
        val thumbs = obj.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?: obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: return ""
        var best = ""
        var bestW = -1
        for (i in 0 until thumbs.length()) {
            val t = thumbs.optJSONObject(i) ?: continue
            val w = t.optInt("width", 0)
            val u = t.optString("url")
            if (u.isNotEmpty() && w >= bestW) {
                bestW = w
                best = u
            }
        }
        return best
    }
}
