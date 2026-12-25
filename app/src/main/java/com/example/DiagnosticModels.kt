package com.example

enum class EventCategory(val label: String) {
    DISPLAY("DISPLAY"),
    USB("USB"),
    DP_ALT("DP ALT"),
    POWER("POWER"),
    LOGCAT("LOGCAT"),
    DEX("DEX"),
    STRESS("STRESS"),
    SYSTEM("SYSTEM")
}

enum class EventSeverity(val label: String) {
    INFO("INFO"),
    OK("OK"),
    WARN("WARN"),
    DROP("DROP")
}

enum class LogFilter(val label: String) {
    ALL("ALL"),
    DROP("DROPS"),
    DP_HDMI("DP/HDMI"),
    USB("USB"),
    POWER("POWER"),
    DEX("DEX"),
    LOGCAT("LOGCAT");

    fun matches(event: DiagnosticEvent): Boolean = when (this) {
        ALL -> true
        DROP -> event.severity == EventSeverity.DROP || event.severity == EventSeverity.WARN
        DP_HDMI -> event.category == EventCategory.DISPLAY ||
            event.category == EventCategory.DP_ALT ||
            event.category == EventCategory.STRESS
        USB -> event.category == EventCategory.USB
        POWER -> event.category == EventCategory.POWER
        DEX -> event.category == EventCategory.DEX
        LOGCAT -> event.category == EventCategory.LOGCAT
    }
}

enum class ProbeAccess(val label: String) {
    LIVE("LIVE"),
    PARTIAL("PARTIAL"),
    SELINUX_RESTRICTED("SELinux Restricted")
}

enum class StressPattern(val label: String, val subtitle: String) {
    COLOR_BARS("Color Bars", "Chroma & HDMI signal lock"),
    CHECKERBOARD("Checkerboard", "1px / 8px high-freq link integrity"),
    SYNC_BAR("Sync Bar", "Motion tear, FPS & frame-gap probe"),
    POWER_PULSE("Power Pulse", "Black/white peak draw brownout test")
}

data class DiagnosticEvent(
    val id: Long,
    val timestampMs: Long,
    val category: EventCategory,
    val severity: EventSeverity,
    val tag: String,
    val title: String,
    val detail: String = "",
    val rawPayload: String = ""
)

data class PowerSample(
    val timestampMs: Long,
    val voltageMv: Int,
    val currentMa: Int,
    val tempTenthsC: Int,
    val levelPct: Int,
    val plugType: String,
    val isCharging: Boolean
)

data class DisplaySnapshot(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshHz: Float,
    val state: String,
    val modeCount: Int,
    val isExternal: Boolean
)

data class DpAltSnapshot(
    val portState: String = "Unknown",
    val dataRole: String = "Unknown",
    val powerRole: String = "Unknown",
    val orientation: String = "Unknown",
    val powerMode: String = "Unknown",
    val vconnSource: String = "Unknown",
    val altModeSvids: String = "None visible",
    val dpModeActive: Boolean = false,
    val drmConnector: String = "Unavailable",
    val drmStatus: String = "Unavailable",
    val drmModes: String = "—",
    val extconSummary: String = "Unavailable",
    val usbDevicesSummary: String = "No USB devices",
    val billboardDetected: Boolean = false,
    val probeAccess: ProbeAccess = ProbeAccess.SELINUX_RESTRICTED,
    val note: String = "",
    val timestampMs: Long = 0L
)

data class LinkMetrics(
    val activeDisplay: DisplaySnapshot? = null,
    val activeSinceMs: Long = 0L,
    val lastDurationMs: Long = -1L,
    val shortestDropMs: Long = -1L,
    val longestLinkMs: Long = -1L,
    val connectCount: Int = 0,
    val disconnectCount: Int = 0,
    val flapCount: Int = 0,
    val usbAttachCount: Int = 0,
    val usbDetachCount: Int = 0,
    val powerDropCount: Int = 0,
    val logcatMatchedCount: Int = 0,
    val dexState: String = "Inactive",
    val dexFailCount: Int = 0,
    val lastDexReason: String = "—",
    val rootCauseHint: String = "Waiting for USB-C or HDMI link activity…",
    val rootCauseSeverity: EventSeverity = EventSeverity.INFO
)

data class LogcatStatus(
    val permissionGranted: Boolean = false,
    val isRunning: Boolean = false,
    val matchedLines: Int = 0,
    val lastSignature: String = "None",
    val errorMessage: String = ""
)

data class StressStats(
    val isActive: Boolean = false,
    val pattern: StressPattern = StressPattern.SYNC_BAR,
    val autoLaunchOnConnect: Boolean = false,
    val fps: Float = 0f,
    val frameCount: Long = 0L,
    val frameStalls: Int = 0,
    val maxFrameGapMs: Long = 0L
)
