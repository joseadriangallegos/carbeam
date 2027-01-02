package dev.carbeam.app

import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicInteger

/**
 * Root-only helper to detect currently open & running apps in Android Recents
 * and cleanly stop them via `am force-stop <pkg>`.
 *
 * Uses a single persistent `su` shell so Magisk does NOT spam superuser toasts
 * every time the running apps list refreshes or an app is closed.
 */
object RootAppManager {

    private val TASK_PKG_REGEX = Regex("""(?:realActivity|origActivity|cmp)=([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
    private val AFFINITY_PKG_REGEX = Regex("""A=\d+:([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)""")

    private val IGNORED_PACKAGES = setOf(
        "dev.carbeam.app",
        "com.android.systemui",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.android.settings"
    )

    private const val MARKER = "---CARBEAM_PROCS---"

    private val shellLock = Any()
    private val cmdSeq = AtomicInteger(0)
    private var suProc: Process? = null
    private var suWriter: BufferedWriter? = null
    private var suReader: BufferedReader? = null

    private fun ensureShellLocked(): Boolean {
        val existing = suProc
        if (existing != null && existing.isAlive && suWriter != null && suReader != null) {
            return true
        }
        closeShellLocked()
        return runCatching {
            val proc = ProcessBuilder("su").redirectErrorStream(true).start()
            suProc = proc
            suWriter = BufferedWriter(OutputStreamWriter(proc.outputStream))
            suReader = BufferedReader(InputStreamReader(proc.inputStream))
            true
        }.getOrDefault(false)
    }

    private fun closeShellLocked() {
        runCatching { suWriter?.close() }
        runCatching { suReader?.close() }
        runCatching { suProc?.destroy() }
        suWriter = null
        suReader = null
        suProc = null
    }

    private fun runInPersistentSu(command: String): String? {
        synchronized(shellLock) {
            if (!ensureShellLocked()) return null
            val seq = cmdSeq.incrementAndGet()
            val endMarker = "__CARBEAM_CMD_DONE_${seq}__"
            return runCatching {
                val w = suWriter!!
                val r = suReader!!
                w.write(command)
                w.newLine()
                w.write("echo '$endMarker'")
                w.newLine()
                w.flush()

                val sb = StringBuilder()
                while (true) {
                    val line = r.readLine() ?: break
                    if (line == endMarker) break
                    sb.append(line).append('\n')
                }
                sb.toString()
            }.onFailure { err ->
                Log.w("CarBeamRootApps", "Persistent su command failed: ${err.message}")
                closeShellLocked()
            }.getOrNull()
        }
    }

    fun queryRunningPackages(knownLauncherPackages: Set<String>): Set<String> {
        val output = runInPersistentSu("dumpsys activity recents; echo '$MARKER'; ps -A -o NAME")
            ?: return emptySet()
        return parseRunningRecentPackages(output, knownLauncherPackages)
    }

    internal fun parseRunningRecentPackages(combinedOutput: String, knownLauncherPackages: Set<String>): Set<String> {
        val parts = combinedOutput.split(MARKER, limit = 2)
        val recentsPart = parts.getOrElse(0) { "" }
        val procsPart = parts.getOrElse(1) { "" }

        val liveProcesses = HashSet<String>()
        for (rawLine in procsPart.lineSequence()) {
            val name = rawLine.trim().substringBefore(':')
            if (name.contains('.')) {
                liveProcesses.add(name)
            }
        }

        val result = LinkedHashSet<String>()
        for (line in recentsPart.lineSequence()) {
            TASK_PKG_REGEX.findAll(line).forEach { m ->
                val pkg = m.groupValues[1]
                if (pkg !in IGNORED_PACKAGES &&
                    pkg in liveProcesses &&
                    (knownLauncherPackages.isEmpty() || pkg in knownLauncherPackages)
                ) {
                    result.add(pkg)
                }
            }
            AFFINITY_PKG_REGEX.findAll(line).forEach { m ->
                val pkg = m.groupValues[1]
                if (pkg !in IGNORED_PACKAGES &&
                    pkg in liveProcesses &&
                    (knownLauncherPackages.isEmpty() || pkg in knownLauncherPackages)
                ) {
                    result.add(pkg)
                }
            }
        }
        return result
    }

    fun forceStopApp(packageName: String): Boolean {
        if (!packageName.matches(Regex("^[a-zA-Z0-9_.]+$"))) return false
        return runInPersistentSu("am force-stop $packageName") != null
    }
}
