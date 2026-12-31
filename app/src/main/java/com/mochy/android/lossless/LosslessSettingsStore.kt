package com.mochy.android.lossless

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class OpenSubsonicAuthMode {
    API_KEY,
    TOKEN_SALT,
}

data class OpenSubsonicConfig(
    val serverUrl: String = "",
    val authMode: OpenSubsonicAuthMode = OpenSubsonicAuthMode.API_KEY,
    val username: String = "",
    val apiKey: String = "",
    val secret: String = "",
    val allowInsecureHttp: Boolean = false,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && when (authMode) {
            OpenSubsonicAuthMode.API_KEY -> apiKey.isNotBlank()
            OpenSubsonicAuthMode.TOKEN_SALT -> username.isNotBlank() && secret.isNotBlank()
        }
}

data class LosslessSettings(
    val wifiOnlyLossless: Boolean = true,
    val internetArchiveEnabled: Boolean = true,
    val internetArchiveAutoSwap: Boolean = false,
    val subsonic: OpenSubsonicConfig = OpenSubsonicConfig(),
)

/**
 * Persists lossless toggles in standard preferences and encrypts OpenSubsonic server URL,
 * username, API key, and secret using an Android Keystore AES-256-GCM key.
 */
class LosslessSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("mochy_lossless_prefs", Context.MODE_PRIVATE)
    private val vault = context.getSharedPreferences("mochy_lossless_vault", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<LosslessSettings> = _settings.asStateFlow()

    private fun load(): LosslessSettings {
        val modeRaw = prefs.getString("subsonicAuthMode", OpenSubsonicAuthMode.API_KEY.name)
        val authMode = runCatching { OpenSubsonicAuthMode.valueOf(modeRaw.orEmpty()) }
            .getOrDefault(OpenSubsonicAuthMode.API_KEY)
        return LosslessSettings(
            wifiOnlyLossless = prefs.getBoolean("wifiOnlyLossless", true),
            internetArchiveEnabled = prefs.getBoolean("internetArchiveEnabled", true),
            internetArchiveAutoSwap = prefs.getBoolean("internetArchiveAutoSwap", false),
            subsonic = OpenSubsonicConfig(
                serverUrl = decryptField("serverUrl"),
                authMode = authMode,
                username = decryptField("username"),
                apiKey = decryptField("apiKey"),
                secret = decryptField("secret"),
                allowInsecureHttp = prefs.getBoolean("allowInsecureHttp", false),
            ),
        )
    }

    fun updateToggles(transform: (LosslessSettings) -> LosslessSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putBoolean("wifiOnlyLossless", next.wifiOnlyLossless)
            .putBoolean("internetArchiveEnabled", next.internetArchiveEnabled)
            .putBoolean("internetArchiveAutoSwap", next.internetArchiveAutoSwap)
            .putBoolean("allowInsecureHttp", next.subsonic.allowInsecureHttp)
            .putString("subsonicAuthMode", next.subsonic.authMode.name)
            .apply()
    }

    fun saveSubsonicConfig(config: OpenSubsonicConfig) {
        val normalized = config.copy(
            serverUrl = normalizeServerUrl(config.serverUrl),
            username = config.username.trim(),
            apiKey = config.apiKey.trim(),
            secret = config.secret,
        )
        val next = _settings.value.copy(subsonic = normalized)
        _settings.value = next
        prefs.edit()
            .putBoolean("allowInsecureHttp", normalized.allowInsecureHttp)
            .putString("subsonicAuthMode", normalized.authMode.name)
            .apply()
        vault.edit()
            .putString("serverUrl", encryptField(normalized.serverUrl))
            .putString("username", encryptField(normalized.username))
            .putString("apiKey", encryptField(normalized.apiKey))
            .putString("secret", encryptField(normalized.secret))
            .apply()
    }

    fun clearSubsonicConfig() {
        val next = _settings.value.copy(subsonic = OpenSubsonicConfig())
        _settings.value = next
        prefs.edit()
            .putBoolean("allowInsecureHttp", false)
            .apply()
        vault.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptField(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        }.getOrDefault("")
    }

    private fun decryptField(key: String): String {
        val blob = vault.getString(key, null) ?: return ""
        val sep = blob.indexOf(':')
        if (sep <= 0) return ""
        return runCatching {
            val iv = Base64.decode(blob.substring(0, sep), Base64.NO_WRAP)
            val ct = Base64.decode(blob.substring(sep + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "mochy_lossless_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun normalizeServerUrl(raw: String): String =
            raw.trim().trimEnd('/')

        /**
         * Validates server URL scheme: HTTPS is required unless [allowInsecureHttp] is explicitly enabled.
         */
        fun isServerUrlAllowed(rawUrl: String, allowInsecureHttp: Boolean): Boolean {
            val u = normalizeServerUrl(rawUrl).lowercase(java.util.Locale.US)
            return when {
                u.startsWith("https://") -> u.length > "https://".length
                u.startsWith("http://") -> allowInsecureHttp && u.length > "http://".length
                else -> false
            }
        }
    }
}
