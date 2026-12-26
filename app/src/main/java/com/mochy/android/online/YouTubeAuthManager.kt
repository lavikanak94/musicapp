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

    fun isSignedIn(): Boolean = cookieHeader.isNotEmpty() && sapisid.isNotEmpty()

    fun getCookieHeader(): String = cookieHeader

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

    fun authHeaders(origin: String = ORIGIN): Map<String, String> {
        if (!isSignedIn()) return emptyMap()
        val ts = System.currentTimeMillis() / 1000L
        return mapOf(
            "Cookie" to cookieHeader,
            "Authorization" to sapisidHash(sapisid, ts, origin),
            "X-Goog-AuthUser" to "0",
        )
    }

    fun signOut() {
        cookieHeader = ""
        sapisid = ""
        prefs.edit().remove(KEY_COOKIES).apply()
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }

    companion object {
        private const val PREFS_NAME = "mochy_yt_auth"
        private const val KEY_COOKIES = "cookie_header"
        const val ORIGIN = "https://music.youtube.com"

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
