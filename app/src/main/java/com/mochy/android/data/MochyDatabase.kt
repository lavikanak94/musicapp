package com.mochy.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mochy.android.lyrics.LrcParser
import com.mochy.android.lyrics.ParsedLyrics
import com.mochy.android.lyrics.hasUsableLyrics
import org.json.JSONArray
import org.json.JSONObject

data class SavedPlaylist(
    val id: Long,
    val name: String,
    val trackCount: Int,
)

data class FollowedArtist(
    val browseId: String,
    val name: String,
    val thumbnailUrl: String = "",
    val subscribers: String = "",
    val followedAtMs: Long = 0L,
)

data class RecentSearchEntry(
    val query: String,
    val title: String = "",
    val artUrl: String = "",
    val timestampMs: Long = 0L,
    val entityKey: String = "",
    val entityType: String = "", // "song", "artist", "album", "playlist", "video"
    val subtitle: String = "",
    val ytVideoId: String = "",
    val browseId: String = "",
    val artistBrowseId: String = "",
    val albumBrowseId: String = "",
    val isLocal: Boolean = false,
    val trackJson: String = "",
) {
    val stableKey: String get() = entityKey.ifEmpty { "q:$query" }
    val displayTitle: String get() = title.ifEmpty { query }
    fun toTrackOrNull(): Track? = if (trackJson.isNotEmpty()) MochyDatabase.decodeTrackJson(trackJson) else null
}

data class CachedLyricsEntry(
    val found: Boolean,
    val lyrics: ParsedLyrics?,
    val offsetMs: Long,
    val expiresAtMs: Long,
)

/**
 * SQLite WAL persistence for likes, playlists, play history, queue state, recent searches, and lyrics cache.
 */
class MochyDatabase(context: Context) : SQLiteOpenHelper(context, "mochy.db", null, 2) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE likes (
                track_key TEXT PRIMARY KEY,
                track_json TEXT NOT NULL,
                liked_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE playlist_tracks (
                playlist_id INTEGER NOT NULL,
                position INTEGER NOT NULL,
                track_key TEXT NOT NULL,
                track_json TEXT NOT NULL,
                PRIMARY KEY (playlist_id, position),
                FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE play_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_key TEXT NOT NULL,
                track_json TEXT NOT NULL,
                played_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE queue_state (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                queue_json TEXT NOT NULL,
                active_index INTEGER NOT NULL,
                position_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE recent_searches (
                query TEXT PRIMARY KEY,
                title TEXT NOT NULL DEFAULT '',
                art_url TEXT NOT NULL DEFAULT '',
                searched_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE lyrics_cache (
                cache_key TEXT PRIMARY KEY,
                found INTEGER NOT NULL,
                raw_format TEXT NOT NULL,
                source TEXT NOT NULL,
                raw_payload TEXT NOT NULL,
                offset_ms INTEGER NOT NULL DEFAULT 0,
                fetched_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS followed_artists (
                browse_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                thumbnail_url TEXT NOT NULL DEFAULT '',
                subscribers TEXT NOT NULL DEFAULT '',
                followed_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS followed_artists (
                    browse_id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    thumbnail_url TEXT NOT NULL DEFAULT '',
                    subscribers TEXT NOT NULL DEFAULT '',
                    followed_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
        android.util.Log.i("MochyDb", "onUpgrade oldVersion=$oldVersion newVersion=$newVersion")
    }

    fun isArtistFollowed(browseId: String): Boolean {
        if (browseId.isBlank()) return false
        readableDatabase.rawQuery(
            "SELECT 1 FROM followed_artists WHERE browse_id = ? LIMIT 1",
            arrayOf(browseId.trim()),
        ).use { return it.moveToFirst() }
    }

    fun toggleFollowArtist(artist: FollowedArtist): Boolean {
        val key = artist.browseId.trim()
        if (key.isEmpty()) return false
        val db = writableDatabase
        return if (isArtistFollowed(key)) {
            db.delete("followed_artists", "browse_id = ?", arrayOf(key))
            false
        } else {
            val cv = ContentValues().apply {
                put("browse_id", key)
                put("name", artist.name.trim().ifEmpty { "Artist" })
                put("thumbnail_url", artist.thumbnailUrl)
                put("subscribers", artist.subscribers)
                put("followed_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("followed_artists", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    fun getFollowedArtists(): List<FollowedArtist> {
        val out = mutableListOf<FollowedArtist>()
        readableDatabase.rawQuery(
            "SELECT browse_id, name, thumbnail_url, subscribers, followed_at FROM followed_artists ORDER BY followed_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += FollowedArtist(
                    browseId = c.getString(0),
                    name = c.getString(1),
                    thumbnailUrl = c.getString(2),
                    subscribers = c.getString(3),
                    followedAtMs = c.getLong(4),
                )
            }
        }
        return out
    }

    fun isLiked(track: Track): Boolean {
        val key = trackKey(track)
        readableDatabase.rawQuery("SELECT 1 FROM likes WHERE track_key = ? LIMIT 1", arrayOf(key)).use {
            return it.moveToFirst()
        }
    }

    fun toggleLike(track: Track): Boolean {
        val key = trackKey(track)
        val db = writableDatabase
        return if (isLiked(track)) {
            db.delete("likes", "track_key = ?", arrayOf(key))
            false
        } else {
            val cv = ContentValues().apply {
                put("track_key", key)
                put("track_json", encodeTrack(track).toString())
                put("liked_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("likes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    fun getLikedTracks(): List<Track> {
        val out = mutableListOf<Track>()
        readableDatabase.rawQuery("SELECT track_json FROM likes ORDER BY liked_at DESC", null).use { c ->
            while (c.moveToNext()) decodeTrack(c.getString(0))?.let { out += it }
        }
        return out
    }

    fun getPlaylists(): List<SavedPlaylist> {
        val out = mutableListOf<SavedPlaylist>()
        readableDatabase.rawQuery(
            """
            SELECT p.id, p.name, COUNT(pt.track_key)
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
            GROUP BY p.id
            ORDER BY p.created_at DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += SavedPlaylist(c.getLong(0), c.getString(1), c.getInt(2))
            }
        }
        return out
    }

    fun createPlaylist(name: String): Long {
        val clean = name.trim()
        if (clean.isEmpty()) return -1L
        val cv = ContentValues().apply {
            put("name", clean)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("playlists", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun addTrackToPlaylist(playlistId: Long, track: Track) {
        val db = writableDatabase
        val nextPos = db.rawQuery(
            "SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_tracks WHERE playlist_id = ?",
            arrayOf(playlistId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val cv = ContentValues().apply {
            put("playlist_id", playlistId)
            put("position", nextPos)
            put("track_key", trackKey(track))
            put("track_json", encodeTrack(track).toString())
        }
        db.insert("playlist_tracks", null, cv)
    }

    fun getPlaylistTracks(playlistId: Long): List<Track> {
        val out = mutableListOf<Track>()
        readableDatabase.rawQuery(
            "SELECT track_json FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC",
            arrayOf(playlistId.toString()),
        ).use { c ->
            while (c.moveToNext()) decodeTrack(c.getString(0))?.let { out += it }
        }
        return out
    }

    fun recordPlay(track: Track) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("track_key", trackKey(track))
            put("track_json", encodeTrack(track).toString())
            put("played_at", System.currentTimeMillis())
        }
        db.insert("play_history", null, cv)
        // Keep last 200 plays
        db.execSQL("DELETE FROM play_history WHERE id NOT IN (SELECT id FROM play_history ORDER BY played_at DESC LIMIT 200)")
    }

    fun getHistory(limit: Int = 40): List<Track> {
        val out = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        readableDatabase.rawQuery(
            "SELECT track_key, track_json FROM play_history ORDER BY played_at DESC LIMIT ?",
            arrayOf((limit * 3).toString()),
        ).use { c ->
            while (c.moveToNext() && out.size < limit) {
                val key = c.getString(0)
                if (seen.add(key)) {
                    decodeTrack(c.getString(1))?.let { out += it }
                }
            }
        }
        return out
    }

    fun clearHistory() {
        writableDatabase.delete("play_history", null, null)
    }

    fun saveQueueState(queue: List<Track>, activeIndex: Int, positionMs: Long) {
        val arr = JSONArray()
        for (t in queue.take(150)) arr.put(encodeTrack(t))
        val cv = ContentValues().apply {
            put("id", 1)
            put("queue_json", arr.toString())
            put("active_index", activeIndex.coerceAtLeast(0))
            put("position_ms", positionMs.coerceAtLeast(0L))
        }
        writableDatabase.insertWithOnConflict("queue_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadQueueState(): Triple<List<Track>, Int, Long>? {
        readableDatabase.rawQuery("SELECT queue_json, active_index, position_ms FROM queue_state WHERE id = 1", null)
            .use { c ->
                if (!c.moveToFirst()) return null
                val arr = runCatching { JSONArray(c.getString(0)) }.getOrNull() ?: return null
                val list = mutableListOf<Track>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { decodeTrack(it.toString())?.let { t -> list += t } }
                }
                if (list.isEmpty()) return null
                return Triple(list, c.getInt(1).coerceIn(0, list.lastIndex), c.getLong(2).coerceAtLeast(0L))
            }
    }

    fun addRecentSearch(query: String, title: String = "", artUrl: String = "") {
        val clean = query.trim()
        if (clean.length < 2) return
        val cv = ContentValues().apply {
            put("query", clean)
            put("title", title)
            put("art_url", artUrl)
            put("searched_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("recent_searches", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun ensureRecentEntitiesTable() {
        writableDatabase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS recent_search_entities (
                entity_key TEXT PRIMARY KEY,
                entity_type TEXT NOT NULL,
                title TEXT NOT NULL,
                subtitle TEXT NOT NULL DEFAULT '',
                art_url TEXT NOT NULL DEFAULT '',
                yt_video_id TEXT NOT NULL DEFAULT '',
                browse_id TEXT NOT NULL DEFAULT '',
                artist_browse_id TEXT NOT NULL DEFAULT '',
                album_browse_id TEXT NOT NULL DEFAULT '',
                is_local INTEGER NOT NULL DEFAULT 0,
                track_json TEXT NOT NULL DEFAULT '',
                searched_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    fun addRecentSearchEntity(entry: RecentSearchEntry) {
        val key = entry.entityKey.trim()
        val displayTitle = entry.title.trim()
        if (key.isEmpty() || displayTitle.isEmpty()) return
        ensureRecentEntitiesTable()
        val cv = ContentValues().apply {
            put("entity_key", key)
            put("entity_type", entry.entityType)
            put("title", displayTitle)
            put("subtitle", entry.subtitle)
            put("art_url", entry.artUrl)
            put("yt_video_id", entry.ytVideoId)
            put("browse_id", entry.browseId)
            put("artist_browse_id", entry.artistBrowseId)
            put("album_browse_id", entry.albumBrowseId)
            put("is_local", if (entry.isLocal) 1 else 0)
            put("track_json", entry.trackJson)
            put("searched_at", if (entry.timestampMs > 0L) entry.timestampMs else System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("recent_search_entities", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun removeRecentSearchEntity(entityKey: String) {
        ensureRecentEntitiesTable()
        writableDatabase.delete("recent_search_entities", "entity_key = ?", arrayOf(entityKey))
        writableDatabase.delete("recent_searches", "query = ?", arrayOf(entityKey.removePrefix("q:")))
    }

    fun getRecentSearchEntities(limit: Int = 16): List<RecentSearchEntry> {
        ensureRecentEntitiesTable()
        val out = mutableListOf<RecentSearchEntry>()
        readableDatabase.rawQuery(
            "SELECT entity_key, entity_type, title, subtitle, art_url, yt_video_id, browse_id, artist_browse_id, album_browse_id, is_local, track_json, searched_at FROM recent_search_entities ORDER BY searched_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val title = c.getString(2)
                out += RecentSearchEntry(
                    query = title,
                    title = title,
                    artUrl = c.getString(4),
                    timestampMs = c.getLong(11),
                    entityKey = key,
                    entityType = c.getString(1),
                    subtitle = c.getString(3),
                    ytVideoId = c.getString(5),
                    browseId = c.getString(6),
                    artistBrowseId = c.getString(7),
                    albumBrowseId = c.getString(8),
                    isLocal = c.getInt(9) == 1,
                    trackJson = c.getString(10),
                )
            }
        }
        return out
    }

    fun removeRecentSearch(query: String) {
        writableDatabase.delete("recent_searches", "query = ?", arrayOf(query))
    }

    fun clearRecentSearches() {
        writableDatabase.delete("recent_searches", null, null)
        ensureRecentEntitiesTable()
        writableDatabase.delete("recent_search_entities", null, null)
    }

    fun getRecentSearches(limit: Int = 12): List<RecentSearchEntry> {
        val out = mutableListOf<RecentSearchEntry>()
        readableDatabase.rawQuery(
            "SELECT query, title, art_url, searched_at FROM recent_searches ORDER BY searched_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += RecentSearchEntry(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))
            }
        }
        return out
    }

    fun getLyricsCache(cacheKey: String): CachedLyricsEntry? {
        readableDatabase.rawQuery(
            "SELECT found, raw_format, source, raw_payload, offset_ms, expires_at FROM lyrics_cache WHERE cache_key = ?",
            arrayOf(cacheKey),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val found = c.getInt(0) == 1
            val fmt = c.getString(1)
            val source = c.getString(2)
            val payload = c.getString(3)
            val offset = c.getLong(4)
            val expires = c.getLong(5)
            val now = System.currentTimeMillis()
            if (expires > 0L && now > expires) {
                return null
            }
            val parsed = if (found && payload.isNotEmpty()) {
                val (cleanSource, curator, songId, curatorId) = decodeSourceMeta(source)
                val base = if (fmt == "lyricsplus") {
                    LrcParser.parseLyricsPlusJson(payload, source = cleanSource)
                } else {
                    LrcParser.parse(payload, source = cleanSource)
                }
                base.copy(
                    curator = curator.ifEmpty { base.curator },
                    unisonSongId = songId.ifEmpty { base.unisonSongId },
                    unisonCuratorId = curatorId.ifEmpty { base.unisonCuratorId },
                )
            } else null
            // Ignore poisoned historical cache entries containing only blank or literal "null" lyrics.
            if (found && !hasUsableLyrics(parsed)) return null
            return CachedLyricsEntry(found = found, lyrics = parsed, offsetMs = offset, expiresAtMs = expires)
        }
    }

    fun getLyricOffset(cacheKey: String): Long = getLyricOffsetOrNull(cacheKey) ?: 0L

    fun getLyricOffsetOrNull(cacheKey: String): Long? {
        readableDatabase.rawQuery(
            "SELECT offset_ms FROM lyrics_cache WHERE cache_key = ?",
            arrayOf(cacheKey),
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else null }
    }

    fun saveLyricOffset(cacheKey: String, offsetMs: Long) {
        val db = writableDatabase
        val updated = db.update(
            "lyrics_cache",
            ContentValues().apply { put("offset_ms", offsetMs) },
            "cache_key = ?",
            arrayOf(cacheKey),
        )
        if (updated == 0) {
            val cv = ContentValues().apply {
                put("cache_key", cacheKey)
                put("found", 0)
                put("raw_format", "")
                put("source", "")
                put("raw_payload", "")
                put("offset_ms", offsetMs)
                put("fetched_at", 0L)
                put("expires_at", 1L) // force refetch while preserving offset
            }
            db.insert("lyrics_cache", null, cv)
        }
    }

    fun saveLyricsCache(
        cacheKey: String,
        found: Boolean,
        rawFormat: String,
        source: String,
        rawPayload: String,
        curator: String = "",
        unisonSongId: String = "",
        unisonCuratorId: String = "",
    ) {
        val existingOffset = getLyricOffset(cacheKey)
        val now = System.currentTimeMillis()
        val expires = if (found) now + 30L * 24 * 60 * 60 * 1000 else now + 7L * 24 * 60 * 60 * 1000
        val storedSource = encodeSourceMeta(source, curator, unisonSongId, unisonCuratorId)
        val cv = ContentValues().apply {
            put("cache_key", cacheKey)
            put("found", if (found) 1 else 0)
            put("raw_format", rawFormat)
            put("source", storedSource)
            put("raw_payload", rawPayload)
            put("offset_ms", existingOffset)
            put("fetched_at", now)
            put("expires_at", expires)
        }
        writableDatabase.insertWithOnConflict("lyrics_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteLyricsCache(cacheKey: String) {
        val offset = getLyricOffset(cacheKey)
        writableDatabase.delete("lyrics_cache", "cache_key = ?", arrayOf(cacheKey))
        if (offset != 0L) saveLyricOffset(cacheKey, offset)
    }

    fun clearAllLyricsCache() {
        writableDatabase.delete("lyrics_cache", null, null)
    }

    companion object {
        private data class DecodedSourceMeta(
            val source: String,
            val curator: String,
            val songId: String,
            val curatorId: String,
        )

        private fun encodeSourceMeta(source: String, curator: String, songId: String, curatorId: String): String {
            if (curator.isEmpty() && songId.isEmpty() && curatorId.isEmpty()) return source
            return JSONObject().apply {
                put("s", source)
                if (curator.isNotEmpty()) put("c", curator)
                if (songId.isNotEmpty()) put("id", songId)
                if (curatorId.isNotEmpty()) put("cid", curatorId)
            }.toString()
        }

        private fun decodeSourceMeta(raw: String): DecodedSourceMeta {
            if (!raw.startsWith("{")) return DecodedSourceMeta(raw, "", "", "")
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return DecodedSourceMeta(raw, "", "", "")
            return DecodedSourceMeta(
                source = o.optString("s", raw),
                curator = o.optString("c"),
                songId = o.optString("id"),
                curatorId = o.optString("cid"),
            )
        }

        fun trackKey(t: Track): String =
            if (t.isOnline && t.ytVideoId.isNotEmpty()) "yt:${t.ytVideoId}"
            else "loc:${t.uriString}"

        fun encodeTrackJson(t: Track): String = encodeTrack(t).toString()

        fun decodeTrackJson(raw: String): Track? = decodeTrack(raw)

        private fun encodeTrack(t: Track): JSONObject = JSONObject().apply {
            put("id", t.id)
            put("uriString", if (t.isOnline) "" else t.uriString) // online URLs expire, re-resolve on play
            put("title", t.title)
            put("artist", t.artist)
            put("album", t.album)
            put("durationMs", t.durationMs)
            put("mimeType", t.mimeType)
            put("sizeBytes", t.sizeBytes)
            put("bitrateBps", t.bitrateBps)
            put("sampleRateHz", t.sampleRateHz)
            put("bitsPerSample", t.bitsPerSample)
            put("albumId", t.albumId)
            put("filePath", t.filePath)
            put("ytVideoId", t.ytVideoId)
            put("artUrl", t.artUrl)
            put("isOnline", t.isOnline)
            if (t.albumArtist.isNotEmpty()) put("albumArtist", t.albumArtist)
            if (t.year > 0) put("year", t.year)
            if (t.matchedLocalPath.isNotEmpty()) put("matchedLocalPath", t.matchedLocalPath)
            if (t.artistBrowseId.isNotEmpty()) put("artistBrowseId", t.artistBrowseId)
            if (t.albumBrowseId.isNotEmpty()) put("albumBrowseId", t.albumBrowseId)
            if (t.preferVideo) put("preferVideo", true)
        }

        private fun decodeTrack(raw: String): Track? = runCatching {
            val o = JSONObject(raw)
            Track(
                id = o.optLong("id"),
                uriString = o.optString("uriString"),
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                durationMs = o.optLong("durationMs"),
                mimeType = o.optString("mimeType"),
                sizeBytes = o.optLong("sizeBytes"),
                bitrateBps = o.optInt("bitrateBps"),
                sampleRateHz = o.optInt("sampleRateHz"),
                bitsPerSample = o.optInt("bitsPerSample"),
                albumId = o.optLong("albumId"),
                filePath = o.optString("filePath"),
                ytVideoId = o.optString("ytVideoId"),
                artUrl = o.optString("artUrl"),
                isOnline = o.optBoolean("isOnline"),
                albumArtist = o.optString("albumArtist"),
                year = o.optInt("year", 0),
                matchedLocalPath = o.optString("matchedLocalPath"),
                artistBrowseId = o.optString("artistBrowseId"),
                albumBrowseId = o.optString("albumBrowseId"),
                preferVideo = o.optBoolean("preferVideo", false),
            )
        }.getOrNull()
    }
}
