package com.example

import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Formats diagnostic reports strictly in RAM (zero file creation, zero disk writes).
 * Provides safe Binder-sized truncation for Intent.ACTION_SEND inline sharing.
 */
object ReportExporter {

    private const val SHARE_CHAR_LIMIT = 180_000
    private val isoFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun formatTxt(
        context: Context,
        store: DiagnosticStore,
        filter: LogFilter,
        maxChars: Int = Int.MAX_VALUE
    ): String {
        val sb = StringBuilder(4096)
        val metrics = store.getMetrics()
        val dp = store.getDpAltSnapshot()
        val power = store.getLatestPower()
        val logcat = store.getLogcatStatus()
        val events = store.getEvents(filter)

        sb.appendLine("PortPulse Diagnostic Report (In-Memory — Zero Disk Writes)")
        sb.appendLine("Generated: ${formatTime(System.currentTimeMillis())}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | Kernel: ${System.getProperty("os.version") ?: "?"}")
        sb.appendLine("Package: ${context.packageName}")
        sb.appendLine("Filter: ${filter.label} (${events.size} events)")
        sb.appendLine()
        sb.appendLine("=== LINK METRICS ===")
        sb.appendLine("Active Display: ${metrics.activeDisplay?.let { "${it.name} ${it.width}x${it.height}@${String.format(Locale.US, "%.1f", it.refreshHz)}Hz" } ?: "None"}")
        sb.appendLine("Connects: ${metrics.connectCount} | Disconnects: ${metrics.disconnectCount} | Rapid Flaps (<3s): ${metrics.flapCount}")
        sb.appendLine("Last Duration: ${store.formatDuration(metrics.lastDurationMs)} | Shortest: ${store.formatDuration(metrics.shortestDropMs)} | Longest: ${store.formatDuration(metrics.longestLinkMs)}")
        sb.appendLine("USB Attach/Detach: ${metrics.usbAttachCount}/${metrics.usbDetachCount} | Voltage Dips: ${metrics.powerDropCount}")
        sb.appendLine("Samsung DeX: ${metrics.dexState} | Fails: ${metrics.dexFailCount} | Last Reason: ${metrics.lastDexReason}")
        sb.appendLine("Root-Cause Hint: ${metrics.rootCauseHint}")
        sb.appendLine()
        sb.appendLine("=== DP ALT MODE & TYPE-C PROBE (${dp.probeAccess.label}) ===")
        sb.appendLine("Port State: ${dp.portState} | Data: ${dp.dataRole} | Power: ${dp.powerRole} | Orient: ${dp.orientation}")
        sb.appendLine("Power Mode: ${dp.powerMode} | VCONN: ${dp.vconnSource} | Billboard: ${dp.billboardDetected}")
        sb.appendLine("Alt Mode SVIDs: ${dp.altModeSvids}")
        sb.appendLine("DRM: ${dp.drmConnector} -> ${dp.drmStatus} (modes: ${dp.drmModes})")
        sb.appendLine("Extcon: ${dp.extconSummary}")
        sb.appendLine("USB Host Devices: ${dp.usbDevicesSummary}")
        sb.appendLine("Logcat READ_LOGS: granted=${logcat.permissionGranted}, running=${logcat.isRunning}, matched=${logcat.matchedLines}")
        if (power != null) {
            sb.appendLine("Power Now: ${power.voltageMv}mV | ${power.currentMa}mA | ${String.format(Locale.US, "%.1f", power.tempTenthsC / 10f)}°C | ${power.levelPct}% | ${power.plugType}")
        }
        sb.appendLine()
        sb.appendLine("=== EVENT HISTORY (${events.size}) ===")

        val headerLen = sb.length
        val lines = ArrayList<String>(events.size)
        for (e in events) {
            val extra = if (e.detail.isNotBlank()) " | ${e.detail}" else ""
            lines.add("#${e.id} ${formatTime(e.timestampMs)} [${e.severity.label}/${e.category.label}] ${e.tag}: ${e.title}$extra")
        }

        // If capped (for Binder share), keep header + newest tail lines
        var total = headerLen
        val kept = ArrayList<String>()
        for (i in lines.indices.reversed()) {
            val lineLen = lines[i].length + 1
            if (total + lineLen > maxChars) {
                kept.add("... (${i + 1} older events omitted to fit share payload limit) ...")
                break
            }
            kept.add(lines[i])
            total += lineLen
        }
        for (i in kept.indices.reversed()) {
            sb.appendLine(kept[i])
        }
        return sb.toString()
    }

    fun formatCsv(store: DiagnosticStore, filter: LogFilter): String {
        val sb = StringBuilder(4096)
        sb.appendLine("id,timestamp,category,severity,tag,title,detail,raw")
        val events = store.getEvents(filter)
        for (e in events) {
            sb.append(e.id).append(',')
                .append(csv(formatTime(e.timestampMs))).append(',')
                .append(csv(e.category.label)).append(',')
                .append(csv(e.severity.label)).append(',')
                .append(csv(e.tag)).append(',')
                .append(csv(e.title)).append(',')
                .append(csv(e.detail)).append(',')
                .append(csv(e.rawPayload))
                .append('\n')
        }
        return sb.toString()
    }

    fun formatForShare(context: Context, store: DiagnosticStore, filter: LogFilter): String =
        formatTxt(context, store, filter, maxChars = SHARE_CHAR_LIMIT)

    private fun csv(value: String): String {
        val escaped = value.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ")
        return "\"$escaped\""
    }

    fun formatTime(timestampMs: Long): String =
        isoFormat.get()?.format(Date(timestampMs)) ?: timestampMs.toString()
}
