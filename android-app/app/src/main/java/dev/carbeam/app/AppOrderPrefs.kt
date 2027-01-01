package dev.carbeam.app

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap

data class CarAppShortcut(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?
)

data class AppPairShortcut(
    val leftPackage: String,
    val rightPackage: String
) {
    val id: String get() = "$leftPackage|$rightPackage"
}

object AppOrderPrefs {
    private const val PREFS_NAME = "carbeam_prefs"
    private const val KEY_APP_ORDER = "app_order_csv"
    private const val KEY_FAVORITES = "favorite_apps_csv"
    private const val KEY_APP_PAIRS = "app_pairs_csv"

    fun loadOrder(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_ORDER, null)
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").filter { it.isNotBlank() }
    }

    fun saveOrder(context: Context, packageNames: List<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_ORDER, packageNames.joinToString(","))
            .apply()
    }

    fun loadFavorites(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FAVORITES, null)
            .orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(",").filter { it.isNotBlank() }.toSet()
    }

    fun saveFavorites(context: Context, packageNames: Set<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FAVORITES, packageNames.joinToString(","))
            .apply()
    }

    fun loadAppPairs(context: Context): List<AppPairShortcut> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_PAIRS, null)
            .orEmpty()
        return parseAppPairs(raw)
    }

    fun saveAppPairs(context: Context, pairs: List<AppPairShortcut>) {
        val encoded = pairs.distinctBy { it.id }.joinToString(",") { it.id }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_PAIRS, encoded)
            .apply()
    }

    internal fun parseAppPairs(raw: String): List<AppPairShortcut> {
        if (raw.isBlank()) return emptyList()
        return raw.split(",")
            .mapNotNull { entry ->
                val parts = entry.split("|")
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank() && parts[0] != parts[1]) {
                    AppPairShortcut(parts[0].trim(), parts[1].trim())
                } else null
            }
            .distinctBy { it.id }
    }
}
