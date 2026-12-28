package com.mochy.android.online

import android.content.Context
import android.webkit.CookieManager
import java.security.MessageDigest

class YouTubeAuthManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cookieHeader: String = prefs.getString(KEY_COOKIES, "").orEmpty()

    @Volatile
    private var sapisid: String = extractCookieValue(cookieHeader, "SAPISID")
        .ifEmpty { extractCookieValue(cookieHeader, "__Secure-3PAPISID") }

    @Volatile
    private var activeAuthUser: Int = prefs.getInt(KEY_AUTH_USER, 0).coerceAtLeast(0)

    @Volatile
    private var activePageId: String = prefs.getString(KEY_PAGE_ID, "").orEmpty()

    init {
        // Drop legacy key that could hold a primary account obfuscatedGaiaId instead of a Brand pageId.
        if (prefs.contains(LEGACY_KEY_PAGE_ID)) {
            prefs.edit().remove(LEGACY_KEY_PAGE_ID).apply()
        }
    }

    @Volatile
    private var activeDatasyncIdToken: String = prefs.getString(KEY_DATASYNC_TOKEN, "").orEmpty()

    fun isSignedIn(): Boolean = cookieHeader.isNotEmpty() && sapisid.isNotEmpty()

    fun getCookieHeader(): String = cookieHeader

    fun getActiveDatasyncIdToken(): String = activeDatasyncIdToken

    fun setActiveAccount(authUser: Int, pageId: String = "", datasyncIdToken: String = "") {
        val safeAuthUser = authUser.coerceAtLeast(0)
        activeAuthUser = safeAuthUser
        activePageId = pageId
        activeDatasyncIdToken = datasyncIdToken
        prefs.edit()
            .putInt(KEY_AUTH_USER, safeAuthUser)
            .putString(KEY_PAGE_ID, pageId)
            .putString(KEY_DATASYNC_TOKEN, datasyncIdToken)
            .apply()
    }

    fun saveCookieString(rawCookies: String): Boolean {
        val map = parseCookieHeader(rawCookies)
        val sap = map["SAPISID"].orEmpty().ifEmpty { map["__Secure-3PAPISID"].orEmpty() }
        val sid = map["SID"].orEmpty().ifEmpty { map["__Secure-3PSID"].orEmpty() }
        if (sap.isEmpty() || sid.isEmpty()) return false
        val normalized = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
        cookieHeader = normalized
        sapisid = sap
        prefs.edit().putString(KEY_COOKIES, normalized).apply()
        return true
    }

    fun authHeaders(origin: String = ORIGIN): Map<String, String> =
        buildAuthHeaders(
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            authUserIndex = activeAuthUser,
            pageId = activePageId,
            epochSec = System.currentTimeMillis() / 1000L,
            origin = origin,
        )

    fun signOut() {
        cookieHeader = ""
        sapisid = ""
        activeAuthUser = 0
        activePageId = ""
        activeDatasyncIdToken = ""
        prefs.edit()
            .remove(KEY_COOKIES)
            .remove(KEY_AUTH_USER)
            .remove(KEY_PAGE_ID)
            .remove(KEY_DATASYNC_TOKEN)
            .apply()
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }

    companion object {
        private const val PREFS_NAME = "mochy_yt_auth"
        private const val KEY_COOKIES = "cookie_header"
        private const val KEY_AUTH_USER = "active_auth_user"
        private const val LEGACY_KEY_PAGE_ID = "active_page_id"
        private const val KEY_PAGE_ID = "active_brand_page_id"
        private const val KEY_DATASYNC_TOKEN = "active_datasync_token"
        const val ORIGIN = "https://music.youtube.com"

        internal fun buildAuthHeaders(
            cookieHeader: String,
            sapisid: String,
            authUserIndex: Int,
            pageId: String = "",
            epochSec: Long = System.currentTimeMillis() / 1000L,
            origin: String = ORIGIN,
        ): Map<String, String> {
            if (cookieHeader.isEmpty() || sapisid.isEmpty()) return emptyMap()
            val safeIndex = authUserIndex.coerceAtLeast(0)
            return buildMap {
                put("Cookie", cookieHeader)
                put("Authorization", sapisidHash(sapisid, epochSec, origin))
                put("X-Goog-AuthUser", safeIndex.toString())
                if (pageId.isNotBlank()) put("X-Goog-PageId", pageId)
            }
        }

        fun parseCookieHeader(header: String): Map<String, String> {
            val out = linkedMapOf<String, String>()
            for (part in header.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (key.isNotEmpty()) out[key] = value
            }
            return out
        }

        fun extractCookieValue(header: String, name: String): String {
            return parseCookieHeader(header)[name].orEmpty()
        }

        fun sapisidHash(sapisid: String, epochSec: Long, origin: String = ORIGIN): String {
            val input = "$epochSec $sapisid $origin".toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-1").digest(input)
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "SAPISIDHASH ${epochSec}_$hex"
        }
    }
}
