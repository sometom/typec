package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

/**
 * Optional read-only ADB logcat monitor.
 * Activated only when user grants android.permission.READ_LOGS via ADB.
 * Filters Samsung Galaxy S22 DP Alt Mode, Type-C, PDIC, DRM, and DisplayManager tags.
 */
class LogcatMonitor(
    private val context: Context,
    private val store: DiagnosticStore
) {

    companion object {
        private val RELEVANT_TAGS = listOf(
            "secdp", "ccic", "pdic", "extcon", "usbc", "dwc3",
            "max77705", "s2mu", "dp_alt", "displayport", "hpd",
            "displaymanagerservice", "displaypowercontroller", "semdisplaydevice",
            "usbportmanager", "usbhostmanager", "usbdevicemanager",
            "desktopmodemanager", "desktopmodeservice", "semdesktopmode",
            "desktoplauncher", "dexconnection", "samsungdex", "sec_dex",
            "hdmi_dex", "dms", "hdcp", "displayhdcp", "hdmi", "drm"
        )

        private val DEX_TAGS = listOf(
            "desktopmode", "semdesktopmode", "samsungdex", "sec_dex",
            "hdmi_dex", "dexconnection", "desktoplauncher", "dms", "hdcp"
        )

        private val RELEVANT_KEYWORDS = listOf(
            "dp alt", "alt mode", "alt_mode", "0xff01", "ff01",
            "link training", "edid", "hpd", "hdcp", "hard reset", "vdm",
            "billboard", "secdp", "ccic", "pdic", "extcon",
            "typec", "type-c", "moisture", "liquid",
            "dex", "desktopmode", "desktop mode", "knox_desktop", "[dms]",
            "dualmode", "protected buffer"
        )

        fun buildGrantCommand(packageName: String): String =
            "adb shell pm grant $packageName android.permission.READ_LOGS"
    }

    @Volatile
    private var running = false
    private var process: Process? = null
    private var worker: Thread? = null
    private var matchedCount = 0

    fun isPermissionGranted(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    fun refreshStatus() {
        val granted = isPermissionGranted()
        val prev = store.getLogcatStatus()
        store.updateLogcatStatus(
            prev.copy(
                permissionGranted = granted,
                isRunning = running && granted,
                errorMessage = if (!granted && running) "READ_LOGS revoked." else prev.errorMessage
            )
        )
    }

    fun start(): Boolean {
        val granted = isPermissionGranted()
        if (!granted) {
            store.updateLogcatStatus(
                LogcatStatus(
                    permissionGranted = false,
                    isRunning = false,
                    matchedLines = matchedCount,
                    errorMessage = "Grant READ_LOGS via ADB first."
                )
            )
            return false
        }
        if (running) return true

        running = true
        matchedCount = 0
        store.updateLogcatStatus(
            LogcatStatus(
                permissionGranted = true,
                isRunning = true,
                matchedLines = 0,
                lastSignature = "Streaming…",
                errorMessage = ""
            )
        )
        store.recordEvent(
            category = EventCategory.LOGCAT,
            severity = EventSeverity.OK,
            tag = "LCAT+",
            title = "ADB logcat stream started (read-only)",
            detail = "Watching secdp, ccic, pdic, extcon, usbc, DisplayManager, DeX"
        )

        worker = Thread({
            var proc: Process? = null
            try {
                proc = ProcessBuilder("logcat", "-v", "threadtime", "-T", "1")
                    .redirectErrorStream(true)
                    .start()
                process = proc
                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                var line: String?
                while (running) {
                    line = reader.readLine() ?: break
                    processLine(line)
                }
            } catch (t: Throwable) {
                if (running) {
                    store.updateLogcatStatus(
                        LogcatStatus(
                            permissionGranted = isPermissionGranted(),
                            isRunning = false,
                            matchedLines = matchedCount,
                            errorMessage = t.message ?: "logcat error"
                        )
                    )
                    store.recordEvent(
                        category = EventCategory.LOGCAT,
                        severity = EventSeverity.WARN,
                        tag = "LCAT!",
                        title = "Logcat stream stopped",
                        detail = t.message ?: "Unable to read logcat stream"
                    )
                }
            } finally {
                running = false
                try {
                    proc?.destroy()
                } catch (_: Throwable) {
                }
                process = null
                store.updateLogcatStatus(
                    store.getLogcatStatus().copy(
                        permissionGranted = isPermissionGranted(),
                        isRunning = false,
                        matchedLines = matchedCount
                    )
                )
            }
        }, "PortPulse-Logcat").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        val wasRunning = running
        running = false
        try {
            process?.destroy()
        } catch (_: Throwable) {
        }
        process = null
        worker = null
        if (wasRunning) {
            store.recordEvent(
                category = EventCategory.LOGCAT,
                severity = EventSeverity.INFO,
                tag = "LCAT-",
                title = "ADB logcat stream stopped",
                detail = "Matched $matchedCount events"
            )
        }
        store.updateLogcatStatus(
            LogcatStatus(
                permissionGranted = isPermissionGranted(),
                isRunning = false,
                matchedLines = matchedCount,
                lastSignature = store.getLogcatStatus().lastSignature,
                errorMessage = ""
            )
        )
    }

    private fun processLine(line: String) {
        val lower = line.lowercase(Locale.US)
        // Expected threadtime: "MM-DD HH:MM:SS.mmm PID TID LEVEL TAG: message"
        val colonIdx = line.indexOf(": ")
        if (colonIdx <= 0) return
        val header = line.substring(0, colonIdx)
        val message = line.substring(colonIdx + 2)
        val headerTokens = header.trim().split(Regex("\\s+"))
        val level = headerTokens.getOrNull(4) ?: "I"
        val tag = headerTokens.drop(5).joinToString(" ").ifBlank { "kernel" }
        val tagLower = tag.lowercase(Locale.US)

        val matchedTag = RELEVANT_TAGS.any { tagLower.contains(it) }
        val matchedKeyword = RELEVANT_KEYWORDS.any { lower.contains(it) }
        if (!matchedTag && !matchedKeyword) return

        val isDexEvent = DEX_TAGS.any { tagLower.contains(it) } ||
            lower.contains("desktopmode") ||
            lower.contains("desktop mode") ||
            lower.contains("samsungdex") ||
            lower.contains("knox_desktop") ||
            lower.contains("[dms]") ||
            lower.contains("hdcp") ||
            Regex("\\bdex\\b").containsMatchIn(lower)

        val severity = when {
            level == "E" || level == "F" ||
                lower.contains("hard reset") ||
                lower.contains("link training fail") ||
                lower.contains("hdcp authentication failed") ||
                lower.contains("hdcp state: failed") ||
                lower.contains("disconnecting desktop") ||
                lower.contains("detach") ||
                lower.contains("disconnect") ||
                lower.contains("moisture") ||
                lower.contains("billboard") ||
                lower.contains("overheat") -> EventSeverity.DROP
            level == "W" ||
                lower.contains("fail") ||
                lower.contains("error") ||
                lower.contains("timeout") ||
                lower.contains("unsupported") ||
                lower.contains("protected buffer") ||
                lower.contains("edid") ||
                lower.contains("hpd") -> EventSeverity.WARN
            lower.contains("enter_mode") ||
                lower.contains("isdesktopmode = true") ||
                lower.contains("connected") ||
                lower.contains("link up") -> EventSeverity.OK
            else -> EventSeverity.INFO
        }

        matchedCount++
        val compactMsg = if (message.length > 140) message.take(140) + "…" else message
        store.recordEvent(
            category = if (isDexEvent) EventCategory.DEX else EventCategory.LOGCAT,
            severity = severity,
            tag = tag.take(10).uppercase(Locale.US),
            title = compactMsg,
            detail = "level=$level • tag=$tag",
            rawPayload = line
        )
        store.updateLogcatStatus(
            LogcatStatus(
                permissionGranted = true,
                isRunning = true,
                matchedLines = matchedCount,
                lastSignature = "$tag ($level)",
                errorMessage = ""
            )
        )
    }
}
