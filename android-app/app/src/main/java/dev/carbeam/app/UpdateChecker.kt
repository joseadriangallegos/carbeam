package dev.carbeam.app

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdateInfo(
    val latestVersion: String,
    val downloadUrl: String,
    val releasePageUrl: String
)

object UpdateChecker {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/joseadriangallegos/carbeam/releases/latest"

    fun checkLatestRelease(currentVersion: String): ReleaseUpdateInfo? {
        return runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "CarBeam/$currentVersion")
            }
            try {
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                if (tag.isBlank() || !isNewerVersion(currentVersion, tag)) return null

                val htmlUrl = json.optString("html_url").ifBlank {
                    "https://github.com/joseadriangallegos/carbeam/releases/latest"
                }
                var apkUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name")
                        val dl = a.optString("browser_download_url")
                        if (name.endsWith(".apk", ignoreCase = true) && dl.startsWith("https://")) {
                            apkUrl = dl
                            break
                        }
                    }
                }
                ReleaseUpdateInfo(
                    latestVersion = tag.removePrefix("v").removePrefix("V"),
                    downloadUrl = apkUrl,
                    releasePageUrl = htmlUrl
                )
            } finally {
                conn.disconnect()
            }
        }.onFailure {
            Log.d("CarBeamUpdate", "Update check skipped: ${it.message}")
        }.getOrNull()
    }

    internal fun isNewerVersion(current: String, latest: String): Boolean {
        val cur = parseSemver(current)
        val lat = parseSemver(latest)
        val maxLen = maxOf(cur.size, lat.size)
        for (i in 0 until maxLen) {
            val c = cur.getOrElse(i) { 0 }
            val l = lat.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseSemver(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        return cleaned.split('.').map { it.toIntOrNull() ?: 0 }
    }
}
