package com.mochy.android.online

import com.mochy.android.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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
    val itag: Int = 0,
    val client: String = "",
)

data class AccountInfo(
    val signedIn: Boolean,
    val name: String = "",
    val handle: String = "",
    val accounts: List<AccountProfile> = emptyList(),
)

data class AccountProfile(
    val name: String,
    val handle: String = "",
    val pageId: String = "",
    val authUser: Int = 0,
    val isSelected: Boolean = false,
    val datasyncIdToken: String = "",
)

data class AutomixPage(
    val tracks: List<Track> = emptyList(),
    val continuation: String = "",
)

object YouTubeMusicClient {
    private const val ORIGIN = "https://music.youtube.com"
    private const val WEB_REMIX_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val ANDROID_PLAYER_UA = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    const val IOS_PLAYER_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)"
    const val VISIONOS_PLAYER_UA = "com.google.ios.youtube/1.02 (RealityDevice14,1; U; CPU OS 25_6_0 like Mac OS X)"
    const val ANDROID_VR_PLAYER_UA = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val TIMEOUT_MS = 10_000
    private const val DIRECT_PLAYER_TIMEOUT_MS = 4_500
    private const val VISITOR_DATA_TTL_MS = 6L * 60L * 60L * 1000L
    private const val CPN_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    @Volatile
    private var cachedVisitorData: String = ""

    @Volatile
    private var cachedVisitorAtMs: Long = 0L

    private const val NEGATIVE_CLIENT_TTL_MS = 10L * 60L * 1000L
    private val clientNegativeCacheUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal fun isClientNegativeCached(clientName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = clientNegativeCacheUntilMs[clientName.uppercase()] ?: return false
        return StreamRecovery.isNegativeCacheActive(until, nowMs)
    }

    internal fun markClientLoginRequired(clientName: String, nowMs: Long = System.currentTimeMillis()) {
        clientNegativeCacheUntilMs[clientName.uppercase()] = nowMs + NEGATIVE_CLIENT_TTL_MS
    }

    internal fun clearClientNegativeCache() {
        clientNegativeCacheUntilMs.clear()
    }

    internal fun invalidateCachedVisitorData() {
        cachedVisitorData = ""
        cachedVisitorAtMs = 0L
    }

    internal data class DirectPlayerClient(
        val name: String,
        val clientVersion: String,
        val xClientName: String,
        val userAgent: String,
        val deviceMake: String = "",
        val deviceModel: String = "",
        val osName: String = "",
        val osVersion: String = "",
        val androidSdkVersion: Int = 0,
    )

    internal val DIRECT_PLAYER_CLIENTS: List<DirectPlayerClient> = listOf(
        DirectPlayerClient(
            name = "VISIONOS",
            clientVersion = "1.02",
            xClientName = "101",
            userAgent = VISIONOS_PLAYER_UA,
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            osName = "visionOS",
            osVersion = "25.6.0",
        ),
        DirectPlayerClient(
            name = "IOS",
            clientVersion = "20.10.4",
            xClientName = "5",
            userAgent = IOS_PLAYER_UA,
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
        ),
        DirectPlayerClient(
            name = "ANDROID_VR",
            clientVersion = "1.61.48",
            xClientName = "28",
            userAgent = ANDROID_VR_PLAYER_UA,
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32,
        ),
    )

    internal fun generateCpn(length: Int = 16): String {
        val rng = java.util.concurrent.ThreadLocalRandom.current()
        val chars = CharArray(length.coerceAtLeast(1))
        for (i in chars.indices) {
            chars[i] = CPN_CHARS[rng.nextInt(CPN_CHARS.length)]
        }
        return String(chars)
    }

    internal fun extractVisitorData(json: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        return root.optJSONObject("responseContext")?.optString("visitorData").orEmpty().trim()
    }

    internal fun getCachedVisitorData(nowMs: Long = System.currentTimeMillis()): String {
        val v = cachedVisitorData
        return if (v.isNotEmpty() && nowMs - cachedVisitorAtMs < VISITOR_DATA_TTL_MS) v else ""
    }

    internal fun updateCachedVisitorData(value: String, nowMs: Long = System.currentTimeMillis()) {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty()) {
            cachedVisitorData = trimmed
            cachedVisitorAtMs = nowMs
        }
    }

    internal fun buildDirectPlayerPayload(
        videoId: String,
        client: DirectPlayerClient,
        visitorData: String,
        cpn: String,
    ): String {
        val clientObj = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.clientVersion)
            .put("hl", "en")
            .put("gl", "US")
        if (client.deviceMake.isNotEmpty()) clientObj.put("deviceMake", client.deviceMake)
        if (client.deviceModel.isNotEmpty()) clientObj.put("deviceModel", client.deviceModel)
        if (client.osName.isNotEmpty()) clientObj.put("osName", client.osName)
        if (client.osVersion.isNotEmpty()) clientObj.put("osVersion", client.osVersion)
        if (client.androidSdkVersion > 0) clientObj.put("androidSdkVersion", client.androidSdkVersion)
        if (visitorData.isNotEmpty()) clientObj.put("visitorData", visitorData)
        return JSONObject()
            .put("videoId", videoId)
            .put("cpn", cpn)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("context", JSONObject().put("client", clientObj))
            .toString()
    }

    data class DirectResolveResult(
        val streams: List<ResolvedStream>,
        val resolveSource: String,
        val directMs: Long,
        val candidatesProbed: Int,
        val visitorDataCached: Boolean,
        val cpnPrefix: String,
    )

    private val viewsOrPlaysRegex = Regex("""^[\d.,]+[kmb]?\s+(?:plays?|views?|listens?)$""", RegexOption.IGNORE_CASE)

    fun isPlayCountToken(text: String): Boolean = viewsOrPlaysRegex.matches(text.trim())

    suspend fun fetchAccountMenu(authHeaders: Map<String, String>): AccountInfo = withContext(Dispatchers.IO) {
        if (authHeaders.isEmpty()) return@withContext AccountInfo(false)
        val body = postJson("$ORIGIN/youtubei/v1/account/account_menu?prettyPrint=false", webRemixPayload(), authHeaders)
            ?: return@withContext AccountInfo(false)
        val menu = parseAccountMenu(body)
        // Best-effort fetch of multi-account switcher list ("Use YouTube As").
        val listBody = postJson("$ORIGIN/youtubei/v1/account/accounts_list?prettyPrint=false", webRemixPayload(), authHeaders)
        val profiles = listBody?.let(::parseAccountsList).orEmpty()
        menu.copy(accounts = profiles)
    }

    suspend fun fetchLibraryPlaylists(authHeaders: Map<String, String>): List<OnlinePlaylist> = withContext(Dispatchers.IO) {
        if (authHeaders.isEmpty()) return@withContext emptyList()
        val onBehalfOf = authHeaders["X-Goog-PageId"].orEmpty()
        val firstBody = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_liked_playlists"), onBehalfOf),
            authHeaders,
        )
        val first = firstBody?.let(::parseLibraryPlaylists).orEmpty()
        if (first.isNotEmpty()) return@withContext first

        val landingBody = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_library_landing"), onBehalfOf),
            authHeaders,
        )
        landingBody?.let(::parseLibraryPlaylists).orEmpty()
    }

    suspend fun fetchHomeShelves(authHeaders: Map<String, String>): List<OnlineShelf> = withContext(Dispatchers.IO) {
        val body = postJson(
            "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
            webRemixPayload(mapOf("browseId" to "FEmusic_home"), authHeaders["X-Goog-PageId"].orEmpty()),
            authHeaders,
        ) ?: return@withContext emptyList()
        parseHomeShelves(body)
    }

    @Volatile
    private var cachedSongsFilterParams: String = ""

    suspend fun searchSongs(query: String, authHeaders: Map<String, String>): List<Track> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val onBehalfOf = authHeaders["X-Goog-PageId"].orEmpty()
        // Fetch general search first to capture YouTube Music's top musicCardShelfRenderer match.
        val generalBody = postJson(
            "$ORIGIN/youtubei/v1/search?prettyPrint=false",
            webRemixPayload(mapOf("query" to trimmed), onBehalfOf),
            authHeaders,
        ) ?: return@withContext emptyList()
        val generalTracks = parseSearchSongs(generalBody)
        val topCard = generalTracks.firstOrNull()

        val filterParams = cachedSongsFilterParams.ifEmpty {
            extractFilterParam(generalBody, "songs").also { if (it.isNotEmpty()) cachedSongsFilterParams = it }
        }
        val filteredTracks = if (filterParams.isNotEmpty()) {
            postJson(
                "$ORIGIN/youtubei/v1/search?prettyPrint=false",
                webRemixPayload(mapOf("query" to trimmed, "params" to filterParams), onBehalfOf),
                authHeaders,
            )?.let(::parseSearchSongs).orEmpty()
        } else emptyList()

        // Rank official Songs/album masters above video uploads, podcasts, karaoke, and cover reuploads.
        val filteredSet = filteredTracks.mapTo(HashSet()) { it.ytVideoId }
        val merged = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        if (topCard != null && seen.add(topCard.ytVideoId)) merged += topCard
        for (t in filteredTracks) if (seen.add(t.ytVideoId)) merged += t
        for (t in generalTracks) if (seen.add(t.ytVideoId)) merged += t
        merged.sortedByDescending { computeSearchRelevance(trimmed, it, filteredSet, topCard?.ytVideoId) }
    }

    private val variantPenaltyTokens = listOf(
        "live", "remix", "acapella", "cover", "karaoke", "slowed", "reverb",
        "sped up", "made popular", "originally performed", "(lyrics)", "episode",
    )

    internal fun computeSearchRelevance(
        query: String,
        t: Track,
        filteredIds: Set<String> = emptySet(),
        topCardId: String? = null,
    ): Int {
        val qLower = query.trim().lowercase()
        val qTokens = qLower.split(Regex("""\s+""")).filter { it.length >= 2 }
        val titleL = t.title.lowercase()
        val artistL = t.artist.lowercase()
        var score = 0
        for (tok in qTokens) {
            if (titleL.contains(tok)) score += 24
            if (artistL.contains(tok)) score += 34
        }
        if (titleL == qLower || (qTokens.isNotEmpty() && titleL == qTokens.first())) score += 38
        if (t.album.isNotEmpty()) score += 24
        if (t.ytVideoId in filteredIds) score += 16
        if (variantPenaltyTokens.any { token ->
                !qLower.contains(token) && (titleL.contains(token) || artistL.contains(token))
            }
        ) {
            score -= 55
        }
        if (t.ytVideoId == topCardId && t.album.isNotEmpty()) score += 14
        return score
    }

    fun extractFilterParam(json: String, targetLabel: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        val want = targetLabel.lowercase().trim()
        var found = ""
        fun walk(value: Any?) {
            if (found.isNotEmpty()) return
            when (value) {
                is JSONObject -> {
                    value.optJSONObject("chipCloudChipRenderer")?.let { chip ->
                        val label = joinRuns(chip.optJSONObject("text")).lowercase()
                        val params = chip.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("searchEndpoint")
                            ?.optString("params")
                            .orEmpty()
                        if (label == want && params.isNotEmpty()) {
                            found = params
                            return
                        }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()))
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
            }
        }
        walk(root)
        return found
    }

    /**
     * Fetches playlist tracks with continuation pagination (up to 5 pages) so playlists like
     * "Top songs" (101 songs) don't stop at 100 tracks.
     */
    suspend fun fetchPlaylistTracks(playlistId: String, authHeaders: Map<String, String>): List<Track> =
        withContext(Dispatchers.IO) {
            val bid = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
            val onBehalfOf = authHeaders["X-Goog-PageId"].orEmpty()
            val firstBody = postJson(
                "$ORIGIN/youtubei/v1/browse?prettyPrint=false",
                webRemixPayload(mapOf("browseId" to bid), onBehalfOf),
                authHeaders,
            ) ?: return@withContext emptyList()
            val all = mutableListOf<Track>()
            val seen = mutableSetOf<String>()
            fun append(list: List<Track>) {
                for (t in list) if (seen.add(t.ytVideoId)) all += t
            }
            append(parsePlaylistTracks(firstBody))
            var token = extractContinuationToken(firstBody)
            var pages = 1
            while (token.isNotEmpty() && pages < 5) {
                val encToken = encodeQueryParam(token)
                val nextBody = postJson(
                    "$ORIGIN/youtubei/v1/browse?prettyPrint=false&ctoken=$encToken&continuation=$encToken",
                    webRemixPayload(mapOf("continuation" to token), onBehalfOf),
                    authHeaders,
                ) ?: break
                val batch = parsePlaylistTracks(nextBody)
                if (batch.isEmpty()) break
                append(batch)
                token = extractContinuationToken(nextBody)
                pages++
            }
            all
        }

    /**
     * Fetches Infinite Automix (RDAMVM) recommendations from the /next endpoint.
     */
    suspend fun fetchAutomixTracks(
        videoId: String,
        authHeaders: Map<String, String>,
        continuation: String = "",
    ): AutomixPage = withContext(Dispatchers.IO) {
        if (videoId.isBlank() && continuation.isBlank()) return@withContext AutomixPage()
        val extra = if (continuation.isEmpty()) {
            mapOf(
                "videoId" to videoId,
                "playlistId" to "RDAMVM$videoId",
                "isAudioOnly" to "true",
            )
        } else {
            mapOf("continuation" to continuation)
        }
        val url = if (continuation.isEmpty()) {
            "$ORIGIN/youtubei/v1/next?prettyPrint=false"
        } else {
            val encCont = encodeQueryParam(continuation)
            "$ORIGIN/youtubei/v1/next?prettyPrint=false&ctoken=$encCont&continuation=$encCont"
        }
        val body = postJson(
            url,
            webRemixPayload(extra, authHeaders["X-Goog-PageId"].orEmpty()),
            authHeaders,
        ) ?: return@withContext AutomixPage()
        parseAutomixResponse(videoId, body)
    }

    fun parseAutomixResponse(seedVideoId: String, json: String): AutomixPage {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return AutomixPage()
        var panel = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("playlistPanelRenderer")
        if (panel == null) {
            panel = root.optJSONObject("continuationContents")?.optJSONObject("playlistPanelContinuation")
        }
        if (panel == null) return AutomixPage()
        val cont = extractContinuationToken(panel.toString())
        val arr = panel.optJSONArray("contents") ?: return AutomixPage(continuation = cont)
        val out = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        if (seedVideoId.isNotEmpty()) seen += seedVideoId
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val pr = item.optJSONObject("playlistPanelVideoRenderer")
                ?: item.optJSONObject("playlistPanelVideoWrapperRenderer")
                    ?.optJSONObject("primaryRenderer")
                    ?.optJSONObject("playlistPanelVideoRenderer")
                ?: continue
            val vid = pr.optString("videoId").trim()
            if (vid.isEmpty() || !seen.add(vid)) continue
            val title = joinRuns(pr.optJSONObject("title"))
            if (title.isEmpty()) continue
            val durMs = parseDurationMs(joinRuns(pr.optJSONObject("lengthText")))
            val byline = joinRuns(pr.optJSONObject("longBylineText")).ifEmpty { joinRuns(pr.optJSONObject("shortBylineText")) }
            val parts = byline.split(" • ").map { it.trim() }.filter {
                it.isNotEmpty() && !isPlayCountToken(it) && !Regex("""^(19|20)\d{2}$""").matches(it)
            }
            val artist = parts.firstOrNull().orEmpty().ifEmpty { "YouTube Music" }
            val album = parts.getOrNull(1).orEmpty()
            out += Track(
                id = stableOnlineTrackId(vid),
                uriString = "",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                mimeType = "audio/webm",
                sizeBytes = 0L,
                ytVideoId = vid,
                artUrl = extractThumb(pr.optJSONObject("thumbnail")),
                isOnline = true,
            )
        }
        return AutomixPage(tracks = out, continuation = cont)
    }

    /**
     * Direct InnerTube /youtubei/v1/player hot path (VISIONOS -> IOS -> ANDROID_VR).
     * Never falls back blindly to ANDROID (known 1 MiB HTTP 403 cutoff on affected tracks).
     * When [verifyPast1MiB] is false (live tap), returns plain-URL candidates immediately and
     * lets the caller run the 1 MiB check concurrently while ExoPlayer opens byte 0.
     */
    internal suspend fun resolveDirectAudioStreams(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
        verifyPast1MiB: Boolean = false,
        clients: List<DirectPlayerClient> = DIRECT_PLAYER_CLIENTS,
    ): DirectResolveResult = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) {
            return@withContext DirectResolveResult(emptyList(), "direct-none", 0L, 0, false, "")
        }
        val excludedUpper = excludedClients.mapTo(HashSet()) { it.uppercase() }
        val tStart = android.os.SystemClock.elapsedRealtime()
        val visitor = getCachedVisitorData()
        val visitorCached = visitor.isNotEmpty()
        val cpn = generateCpn(16)
        val cpnPrefix = cpn.take(6)
        var totalProbed = 0

        for (client in clients) {
            if (client.name.uppercase() in excludedUpper) continue
            if (isClientNegativeCached(client.name)) {
                android.util.Log.i("MochyStream", "direct skip client=${client.name} vid=$videoId reason=login-required-negcache")
                continue
            }
            val tClient = android.os.SystemClock.elapsedRealtime()
            val headersMap = buildMap<String, String> {
                put("X-YouTube-Client-Name", client.xClientName)
                put("X-YouTube-Client-Version", client.clientVersion)
                if (visitor.isNotEmpty()) put("X-Goog-Visitor-Id", visitor)
            }
            val payload = buildDirectPlayerPayload(videoId, client, visitor, cpn)
            val resp = postJsonWithStatus(
                urlStr = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false&cpn=$cpn",
                body = payload,
                extraHeaders = headersMap,
                userAgent = client.userAgent,
                timeoutMs = DIRECT_PLAYER_TIMEOUT_MS,
            )
            if (resp.body == null) {
                android.util.Log.w(
                    "MochyStream",
                    "direct skip client=${client.name} vid=$videoId http=${resp.httpCode} elapsedMs=${android.os.SystemClock.elapsedRealtime() - tClient} visitorDataCached=$visitorCached cpn=$cpnPrefix",
                )
                continue
            }
            val respVisitor = extractVisitorData(resp.body)
            if (respVisitor.isNotEmpty()) updateCachedVisitorData(respVisitor)

            val parsed = parseDirectAudioStreams(resp.body, client.userAgent)
            if (parsed.isEmpty()) {
                val status = runCatching {
                    JSONObject(resp.body).optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                }.getOrNull().orEmpty()
                if (status.equals("LOGIN_REQUIRED", ignoreCase = true) && client.name.equals("ANDROID_VR", ignoreCase = true)) {
                    markClientLoginRequired(client.name)
                }
                android.util.Log.w(
                    "MochyStream",
                    "direct empty client=${client.name} vid=$videoId playability=$status elapsedMs=${android.os.SystemClock.elapsedRealtime() - tClient} visitorDataCached=$visitorCached cpn=$cpnPrefix",
                )
                continue
            }
            val streamHdrs = StreamHttpHeaders(userAgent = client.userAgent)
            if (!verifyPast1MiB) {
                val tagged = parsed.map { s ->
                    StreamHeadersRegistry.register(s.url, streamHdrs)
                    s.copy(client = client.name)
                }
                val chosen = tagged.first()
                val clen = StreamRecovery.extractContentLengthFromUrl(chosen.url)
                val directMs = android.os.SystemClock.elapsedRealtime() - tStart
                android.util.Log.i(
                    "MochyStream",
                    "resolveSource=direct-${client.name} vid=$videoId itag=${chosen.itag} avgKbps=${chosen.bitrateBps / 1000} clen=$clen directMs=$directMs candidatesProbed=0 visitorDataCached=$visitorCached cpn=$cpnPrefix",
                )
                return@withContext DirectResolveResult(
                    streams = tagged,
                    resolveSource = "direct-${client.name}",
                    directMs = directMs,
                    candidatesProbed = 0,
                    visitorDataCached = visitorCached,
                    cpnPrefix = cpnPrefix,
                )
            }

            for ((idx, candidate) in parsed.withIndex()) {
                totalProbed++
                val probeCode = NewPipeStreamResolver.probePastThresholdOnly(candidate.url, streamHdrs)
                if (probeCode == 206 || probeCode == 200) {
                    val tagged = candidate.copy(client = client.name)
                    StreamHeadersRegistry.register(tagged.url, streamHdrs)
                    val clen = StreamRecovery.extractContentLengthFromUrl(tagged.url)
                    val directMs = android.os.SystemClock.elapsedRealtime() - tStart
                    android.util.Log.i(
                        "MochyStream",
                        "resolveSource=direct-${client.name} vid=$videoId itag=${tagged.itag} avgKbps=${tagged.bitrateBps / 1000} clen=$clen probeCode=$probeCode directMs=$directMs candidatesProbed=$totalProbed visitorDataCached=$visitorCached cpn=$cpnPrefix",
                    )
                    return@withContext DirectResolveResult(
                        streams = listOf(tagged),
                        resolveSource = "direct-${client.name}",
                        directMs = directMs,
                        candidatesProbed = totalProbed,
                        visitorDataCached = visitorCached,
                        cpnPrefix = cpnPrefix,
                    )
                }
                android.util.Log.w(
                    "MochyStream",
                    "direct rejected client=${client.name} vid=$videoId itag=${candidate.itag} probeCode=$probeCode",
                )
                if (StreamRecovery.shouldFailFastSiblingProbesOn403(idx, probeCode)) break
            }
        }
        val directMs = android.os.SystemClock.elapsedRealtime() - tStart
        DirectResolveResult(
            streams = emptyList(),
            resolveSource = "direct-none",
            directMs = directMs,
            candidatesProbed = totalProbed,
            visitorDataCached = visitorCached,
            cpnPrefix = cpnPrefix,
        )
    }

    /**
     * Anonymous direct player fallback — verifies past 1 MiB using VISIONOS -> IOS -> ANDROID_VR
     * (never falls back blindly to ANDROID).
     */
    suspend fun resolveVerifiedAudioStreams(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
    ): List<ResolvedStream> =
        resolveDirectAudioStreams(
            videoId = videoId,
            excludedClients = excludedClients,
            verifyPast1MiB = true,
        ).streams

    suspend fun resolveAudioStream(videoId: String): ResolvedStream? =
        resolveVerifiedAudioStreams(videoId).firstOrNull()

    // ---- Pure parsers (unit-tested) ----

    internal fun encodeQueryParam(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    /** Deterministic 64-bit FNV-1a ID in the negative range so online IDs never collide with MediaStore IDs. */
    internal fun stableOnlineTrackId(videoId: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (b in videoId.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xffL)
            hash *= 0x100000001b3L
        }
        return hash or Long.MIN_VALUE
    }

    fun parseAccountMenu(json: String): AccountInfo {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return AccountInfo(false)
        val hdr = findFirstObject(root, "activeAccountHeaderRenderer") ?: return AccountInfo(false)
        val name = joinRuns(hdr.optJSONObject("accountName"))
        val handle = joinRuns(hdr.optJSONObject("channelHandle"))
        return AccountInfo(signedIn = true, name = name, handle = handle)
    }

    fun parseAccountsList(json: String): List<AccountProfile> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<AccountProfile>()
        val seen = mutableSetOf<String>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> {
                    value.optJSONObject("accountItem")?.let { ai ->
                        val name = joinRuns(ai.optJSONObject("accountName"))
                        val handle = joinRuns(ai.optJSONObject("channelHandle"))
                        val selected = ai.optBoolean("isSelected", false)
                        val tok = ai.optJSONObject("serviceEndpoint")
                            ?.optJSONObject("selectActiveIdentityEndpoint")
                            ?.optJSONArray("supportedTokens")
                        var pageId = ""
                        var authUser = 0
                        var datasyncIdToken = ""
                        if (tok != null) {
                            for (i in 0 until tok.length()) {
                                val t = tok.optJSONObject(i) ?: continue
                                t.optJSONObject("pageIdToken")?.optString("pageId")?.let { if (it.isNotEmpty()) pageId = it }
                                t.optJSONObject("datasyncIdToken")?.optString("datasyncIdToken")?.let {
                                    if (it.isNotEmpty()) datasyncIdToken = it
                                }
                                val au = t.optJSONObject("offlineCacheKeyToken")?.optString("clientCacheKey")
                                if (!au.isNullOrEmpty()) authUser = au.toIntOrNull() ?: authUser
                            }
                        }
                        val dedupKey = "$name|$handle|$pageId|$datasyncIdToken"
                        if (name.isNotEmpty() && seen.add(dedupKey)) {
                            out += AccountProfile(name, handle, pageId, authUser, selected, datasyncIdToken)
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
                                        id = stableOnlineTrackId(vid),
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
                    value.optJSONObject("musicCardShelfRenderer")?.let { card ->
                        val vid = card.optJSONObject("onTap")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId")
                            .orEmpty()
                        val title = joinRuns(card.optJSONObject("title"))
                        if (vid.isNotEmpty() && title.isNotEmpty() && seen.add(vid)) {
                            val sub = joinRuns(card.optJSONObject("subtitle"))
                            val parts = sub.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
                            val durMs = parts.lastOrNull()?.let(::parseDurationMs) ?: 0L
                            val artist = parts.firstOrNull {
                                parseDurationMs(it) == 0L &&
                                    !it.equals("Song", ignoreCase = true) &&
                                    !it.equals("Video", ignoreCase = true) &&
                                    !isPlayCountToken(it)
                            }.orEmpty().ifEmpty { "YouTube Music" }
                            out += Track(
                                id = stableOnlineTrackId(vid),
                                uriString = "",
                                title = title,
                                artist = artist,
                                album = "",
                                durationMs = durMs,
                                mimeType = "audio/webm",
                                sizeBytes = 0L,
                                ytVideoId = vid,
                                artUrl = extractThumb(card.optJSONObject("thumbnail")),
                                isOnline = true,
                            )
                        }
                    }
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

    fun extractContinuationToken(json: String): String {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return ""
        val next = findFirstObject(root, "nextContinuationData")
        return next?.optString("continuation").orEmpty()
    }

    fun parseDirectAudioStreams(json: String, userAgent: String): List<ResolvedStream> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status != "OK") return emptyList()
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return emptyList()
        val durationMs = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()?.times(1000L) ?: 0L
        val out = mutableListOf<Pair<Int, ResolvedStream>>()
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("audio/")) continue
            val xtags = f.optString("xtags").lowercase()
            val track = f.optJSONObject("audioTrack")
            val trackId = track?.optString("id").orEmpty().lowercase()
            if (xtags.contains("drc") || trackId.contains("drc")) continue
            if (track != null && track.has("audioIsDefault") && !track.optBoolean("audioIsDefault", true)) continue
            val url = f.optString("url")
            if (url.isEmpty()) continue
            val itag = f.optInt("itag", 0)
            val avgBps = f.optInt("averageBitrate", 0).coerceAtLeast(0)
            val peakBps = f.optInt("bitrate", 0).coerceAtLeast(0)
            val bps = StreamRecovery.resolveStreamBitrateBps(avgBps, peakBps)
            val clientTag = NewPipeStreamResolver.extractUrlClient(url).ifEmpty { "DIRECT" }
            val pref = when {
                itag == 774 -> 60_000
                itag == 251 -> 50_000
                itag == 250 -> 40_000
                itag == 140 -> 30_000
                mime.contains("opus") || mime.contains("webm") -> 20_000
                else -> 10_000
            }
            out += (bps / 100 + pref) to ResolvedStream(
                url = url,
                mimeType = mime.substringBefore(';'),
                bitrateBps = bps,
                userAgent = userAgent,
                durationMs = durationMs,
                itag = itag,
                client = clientTag,
            )
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    fun parseDirectAudioStream(json: String, userAgent: String): ResolvedStream? =
        parseDirectAudioStreams(json, userAgent).firstOrNull()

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
        val nonDur = parts.filterNot {
            parseDurationMs(it) > 0L ||
                it.equals("Song", ignoreCase = true) ||
                it.equals("Video", ignoreCase = true) ||
                isPlayCountToken(it)
        }
        val artist = nonDur.firstOrNull().orEmpty().ifEmpty { "YouTube Music" }
        val rawAlbum = nonDur.getOrNull(1).orEmpty()
        val album = if (isPlayCountToken(rawAlbum)) "" else rawAlbum
        val art = extractThumb(r.optJSONObject("thumbnail"))
        return Track(
            id = stableOnlineTrackId(vid),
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

    internal fun webRemixPayload(
        extra: Map<String, String> = emptyMap(),
        onBehalfOfUser: String = "",
    ): String {
        val client = JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", "1.20251201.01.00")
            .put("hl", "en")
            .put("gl", "US")
        val context = JSONObject().put("client", client)
        if (onBehalfOfUser.isNotBlank()) {
            context.put("user", JSONObject().put("onBehalfOfUser", onBehalfOfUser))
        }
        val root = JSONObject().put("context", context)
        for ((k, v) in extra) root.put(k, v)
        return root.toString()
    }

    private data class HttpPostResult(val httpCode: Int, val body: String?)

    private fun postJsonWithStatus(
        urlStr: String,
        body: String,
        extraHeaders: Map<String, String>,
        userAgent: String = WEB_REMIX_UA,
        timeoutMs: Int = TIMEOUT_MS,
    ): HttpPostResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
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
            val code = conn.responseCode
            if (code !in 200..299) return HttpPostResult(code, null)
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val vd = extractVisitorData(text)
            if (vd.isNotEmpty()) updateCachedVisitorData(vd)
            HttpPostResult(code, text)
        } catch (_: Throwable) {
            HttpPostResult(-1, null)
        } finally {
            conn?.disconnect()
        }
    }

    private fun postJson(
        urlStr: String,
        body: String,
        extraHeaders: Map<String, String>,
        userAgent: String = WEB_REMIX_UA,
    ): String? = postJsonWithStatus(urlStr, body, extraHeaders, userAgent, TIMEOUT_MS).body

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
            ?: obj.optJSONArray("thumbnails")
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
        return if (best.contains("googleusercontent.com") || best.contains("ggpht.com")) {
            // Upgrade small =w120-h120 search thumbs to crisp 544x544 covers for Now Playing.
            best.replace(Regex("""=w\d+-h\d+[^&]*$"""), "=w544-h544-l90-rj")
                .replace(Regex("""=s\d+[^&]*$"""), "=s544")
        } else best
    }
}
