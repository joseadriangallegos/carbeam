package dev.carbeam.app

import android.content.Context
import java.security.SecureRandom

object PairingPrefs {
    private const val PREFS_NAME = "carbeam_prefs"
    private const val KEY_DEVICE_SECRET = "device_secret_hex"
    private const val KEY_PORTAL_URL = "portal_url"
    private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private val rng = SecureRandom()

    @Volatile
    private var cachedPortalUrl: String = BuildConfig.PORTAL_URL.trim().trimEnd('/')

    val PORTAL_URL: String
        get() = cachedPortalUrl

    val SIGNAL_ENDPOINT: String
        get() = "$PORTAL_URL/api/signal"

    fun init(context: Context) {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PORTAL_URL, null)
        if (!saved.isNullOrBlank()) {
            cachedPortalUrl = normalizePortalUrl(saved) ?: BuildConfig.PORTAL_URL.trim().trimEnd('/')
        }
    }

    fun getPortalUrl(context: Context): String {
        init(context)
        return cachedPortalUrl
    }

    fun setPortalUrl(context: Context, rawUrl: String): String {
        val normalized = normalizePortalUrl(rawUrl) ?: BuildConfig.PORTAL_URL.trim().trimEnd('/')
        cachedPortalUrl = normalized
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PORTAL_URL, normalized)
            .apply()
        return normalized
    }

    internal fun normalizePortalUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val withScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
            else -> "https://$trimmed"
        }
        return withScheme.trimEnd('/')
    }

    fun getOrCreateDeviceSecret(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_SECRET, null)
        if (!existing.isNullOrBlank() && existing.length >= 64) return existing
        return rotateDeviceSecret(context)
    }

    fun rotateDeviceSecret(context: Context): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_SECRET, hex)
            .apply()
        return hex
    }

    fun generateEphemeralCode(): String {
        return buildString(6) {
            repeat(6) {
                append(ALPHABET[rng.nextInt(ALPHABET.length)])
            }
        }
    }
}
