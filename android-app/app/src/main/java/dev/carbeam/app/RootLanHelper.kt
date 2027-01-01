package dev.carbeam.app

import android.util.Log

/**
 * Optional Root LAN helper for rooted Android devices (e.g., Pixel with Magisk).
 * Injects non-RFC1918 aliases (100.64.0.1/32 and 240.3.3.3/32) onto the Wi-Fi Hotspot
 * interface (ap_br_wlan2 / ap0 / swlan0 / wlan1) so WebRTC advertises them as direct
 * local host candidates that Tesla's browser does not block.
 *
 * Silently no-ops on non-rooted devices.
 */
object RootLanHelper {
    private const val TAG = "CarBeamRootLan"

    fun applyIfRooted(): Boolean {
        val script = """
            appops set dev.carbeam.app PROJECT_MEDIA allow 2>/dev/null
            IFACE=${'$'}(ip -o -4 addr show | awk '/ap_br|ap0|softap|swlan|wlan1/ {print ${'$'}2; exit}')
            if [ -n "${'$'}IFACE" ]; then
              ip addr replace 100.64.0.1/32 dev "${'$'}IFACE" 2>/dev/null
              ip addr replace 240.3.3.3/32 dev "${'$'}IFACE" 2>/dev/null
              iptables -C INPUT -i "${'$'}IFACE" -d 100.64.0.1 -j ACCEPT 2>/dev/null || iptables -I INPUT -i "${'$'}IFACE" -d 100.64.0.1 -j ACCEPT 2>/dev/null
              iptables -C INPUT -i "${'$'}IFACE" -d 240.3.3.3 -j ACCEPT 2>/dev/null || iptables -I INPUT -i "${'$'}IFACE" -d 240.3.3.3 -j ACCEPT 2>/dev/null
              iptables -C OUTPUT -o "${'$'}IFACE" -s 100.64.0.1 -j ACCEPT 2>/dev/null || iptables -I OUTPUT -o "${'$'}IFACE" -s 100.64.0.1 -j ACCEPT 2>/dev/null
              iptables -C OUTPUT -o "${'$'}IFACE" -s 240.3.3.3 -j ACCEPT 2>/dev/null || iptables -I OUTPUT -o "${'$'}IFACE" -s 240.3.3.3 -j ACCEPT 2>/dev/null
              echo "ROOT_LAN_OK:${'$'}IFACE"
            else
              echo "ROOT_LAN_NO_HOTSPOT"
            fi
        """.trimIndent()

        return runCatching {
            val proc = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = proc.waitFor()
            Log.i(TAG, "exit=$code out=$out")
            code == 0 && out.contains("ROOT_LAN_OK:")
        }.getOrElse { err ->
            Log.d(TAG, "Root not available: ${err.message}")
            false
        }
    }
}
