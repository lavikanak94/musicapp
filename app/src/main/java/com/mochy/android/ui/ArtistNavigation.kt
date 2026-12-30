package com.mochy.android.ui

import com.mochy.android.online.OnlineArtistPage
import java.util.LinkedHashMap

data class ArtistNavEntry(
    val browseId: String,
    val name: String = "",
    val artUrl: String = "",
)

/**
 * Pure immutable back-stack for Artist -> Related Artist navigation.
 * Pressing Back pops the top entry so Artist A -> Artist B -> Back restores Artist A.
 */
data class ArtistNavStack(
    val entries: List<ArtistNavEntry> = emptyList(),
) {
    val current: ArtistNavEntry? get() = entries.lastOrNull()
    val isNotEmpty: Boolean get() = entries.isNotEmpty()

    fun push(entry: ArtistNavEntry): ArtistNavStack {
        val cleanId = entry.browseId.trim()
        val normalized = entry.copy(browseId = cleanId)
        val top = entries.lastOrNull()
        if (top != null &&
            ((cleanId.isNotEmpty() && top.browseId == cleanId) ||
                (cleanId.isEmpty() && top.browseId.isEmpty() && top.name.equals(entry.name, ignoreCase = true)))
        ) {
            return this
        }
        val next = (entries + normalized).takeLast(MAX_DEPTH)
        return copy(entries = next)
    }

    fun replaceTop(entry: ArtistNavEntry): ArtistNavStack {
        if (entries.isEmpty()) return push(entry)
        return copy(entries = entries.dropLast(1) + entry)
    }

    fun pop(): ArtistNavStack =
        if (entries.isEmpty()) this else copy(entries = entries.dropLast(1))

    fun clear(): ArtistNavStack = ArtistNavStack()

    companion object {
        const val MAX_DEPTH = 12
    }
}

/**
 * Bounded LRU in-memory cache of parsed [OnlineArtistPage] payloads keyed by browseId.
 */
class ArtistPageCache(private val maxEntries: Int = 16) {
    private val map = object : LinkedHashMap<String, OnlineArtistPage>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OnlineArtistPage>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(browseId: String): OnlineArtistPage? =
        if (browseId.isBlank()) null else map[browseId]

    @Synchronized
    fun put(browseId: String, page: OnlineArtistPage) {
        if (browseId.isNotBlank()) {
            map[browseId] = page
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}

/**
 * Monotonic request ID guard so slow responses from a previously viewed artist
 * never overwrite the currently active artist page.
 */
class ArtistRequestGuard {
    private var seq = 0L

    @Synchronized
    fun next(): Long = ++seq

    @Synchronized
    fun invalidate(): Long = ++seq

    @Synchronized
    fun isCurrent(token: Long): Boolean = token == seq
}
