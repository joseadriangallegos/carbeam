package dev.carbeam.app

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Launches two apps side-by-side in Android's native WMShell split-screen mode using root (`su`),
 * waiting for each app to become top-resumed so the phone's home launcher is never accidentally paired.
 */
object RootSplitScreenHelper {
    private const val TAG = "CarBeamSplit"

    @Volatile
    var isLaunchingSplit: Boolean = false
        private set

    fun launchSplitPair(context: Context, leftPkg: String, rightPkg: String) {
        val pm = context.packageManager
        val leftIntent = pm.getLaunchIntentForPackage(leftPkg) ?: return
        val rightIntent = pm.getLaunchIntentForPackage(rightPkg) ?: return

        Thread({
            isLaunchingSplit = true
            try {
                // 0. Exit any existing split-screen cleanly first
                exitExistingSplitIfAny()

                // 1. Launch left app full-screen and wait until it is actually top-resumed
                leftIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                context.startActivity(leftIntent)
                waitUntilTopPackage(leftPkg, timeoutMs = 3000L)
                Thread.sleep(250L)

                // 2. Launch right app full-screen on top of left app and wait until it is top-resumed
                rightIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                context.startActivity(rightIntent)
                waitUntilTopPackage(rightPkg, timeoutMs = 3000L)
                Thread.sleep(250L)

                // 3. Move right app's task into Android WMShell split-screen side stage (position 1 = right/bottom)
                val rightTaskId = findRecentTaskId(rightPkg)
                if (rightTaskId != null && !isTaskAlreadyInMultiWindow(rightTaskId)) {
                    val proc = Runtime.getRuntime().exec(
                        arrayOf(
                            "su", "-c",
                            "dumpsys activity service SystemUIService WMShell splitscreen moveToSideStage $rightTaskId 1"
                        )
                    )
                    proc.waitFor()
                    Log.i(TAG, "Launched split-screen pair $leftPkg + $rightPkg (side taskId=$rightTaskId)")
                } else {
                    Log.w(TAG, "Skipped moveToSideStage for $rightPkg (taskId=$rightTaskId)")
                }
            } catch (err: Throwable) {
                Log.w(TAG, "Split-screen launch error: ${err.message}")
            } finally {
                Thread.sleep(400L)
                isLaunchingSplit = false
            }
        }, "CarBeamSplitLaunch").apply {
            isDaemon = true
            start()
        }
    }

    private fun waitUntilTopPackage(expectedPkg: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val top = getTopResumedPackage()
            if (top == expectedPkg) return true
            runCatching { Thread.sleep(150L) }
        }
        return false
    }

    private fun getTopResumedPackage(): String? {
        return runCatching {
            val proc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "dumpsys activity activities | grep -m1 topResumedActivity")
            )
            val line = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            Regex("""u0\s+([a-zA-Z0-9._]+)/""").find(line)?.groupValues?.getOrNull(1)
        }.getOrNull()
    }

    private fun exitExistingSplitIfAny() {
        runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "dumpsys activity activities"))
            val text = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            val multiRegex = Regex("""Task\{[0-9a-f]+\s+#(\d+)\s+type=standard[^\n]*mode=multi-window""")
            val existingId = multiRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return
            Runtime.getRuntime().exec(
                arrayOf(
                    "su", "-c",
                    "dumpsys activity service SystemUIService WMShell splitscreen exitSplitScreen $existingId"
                )
            ).waitFor()
            Thread.sleep(300L)
        }
    }

    private fun isTaskAlreadyInMultiWindow(taskId: Int): Boolean {
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "dumpsys activity activities"))
            val text = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            Regex("""Task\{[0-9a-f]+\s+#$taskId\b[^\n]*mode=multi-window""").containsMatchIn(text)
        }.getOrDefault(false)
    }

    private fun findRecentTaskId(packageName: String): Int? {
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "dumpsys activity recents"))
            val text = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            val taskRegex = Regex("""Task\{[0-9a-f]+\s+#(\d+)\s+[^\n]*${Regex.escape(packageName)}""")
            taskRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.getOrNull()
    }
}
