package com.example

import android.os.Handler
import android.os.Looper
import java.util.Locale

/**
 * Strict in-memory diagnostic store (zero disk writes).
 * Holds event ring buffer, rolling power samples, link metrics, and root-cause heuristics.
 */
class DiagnosticStore {

    companion object {
        const val MAX_EVENTS = 5000
        const val MAX_POWER_SAMPLES = 120
        const val RAPID_FLAP_THRESHOLD_MS = 3000L
        const val VOLTAGE_DROP_THRESHOLD_MV = 160
        private const val NOTIFY_THROTTLE_MS = 80L
    }

    interface Listener {
        fun onStoreUpdated()
        fun onLinkTransition(connected: Boolean, rapidDrop: Boolean)
    }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<Listener>()

    private val events = ArrayDeque<DiagnosticEvent>(MAX_EVENTS)
    private val powerSamples = ArrayDeque<PowerSample>(MAX_POWER_SAMPLES)

    private var nextEventId = 1L
    private var lastNotifyScheduled = false
    private var lastVoltageMv = -1
    private var lastEventTimeMs = System.currentTimeMillis()
    private var lastConnectVoltageMv = -1

    private var metrics = LinkMetrics()
    private var dpAltSnapshot = DpAltSnapshot()
    private var logcatStatus = LogcatStatus()
    private var stressStats = StressStats()

    private val notifyRunnable = Runnable {
        val snapshotListeners: List<Listener>
        synchronized(lock) {
            lastNotifyScheduled = false
            snapshotListeners = listeners.toList()
        }
        for (listener in snapshotListeners) {
            listener.onStoreUpdated()
        }
    }

    fun addListener(listener: Listener) {
        synchronized(lock) {
            if (!listeners.contains(listener)) {
                listeners.add(listener)
            }
        }
    }

    fun removeListener(listener: Listener) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun recordEvent(
        category: EventCategory,
        severity: EventSeverity,
        tag: String,
        title: String,
        detail: String = "",
        rawPayload: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): DiagnosticEvent {
        val event: DiagnosticEvent
        synchronized(lock) {
            event = DiagnosticEvent(
                id = nextEventId++,
                timestampMs = timestampMs,
                category = category,
                severity = severity,
                tag = tag,
                title = title,
                detail = detail,
                rawPayload = rawPayload
            )
            if (events.size >= MAX_EVENTS) {
                events.removeFirst()
            }
            events.addLast(event)
            lastEventTimeMs = timestampMs
            analyzeLogForHintsLocked(event)
        }
        scheduleNotify()
        return event
    }

    fun onDisplayConnected(display: DisplaySnapshot, timestampMs: Long = System.currentTimeMillis()) {
        val transitionListeners: List<Listener>
        synchronized(lock) {
            val currentVoltage = powerSamples.lastOrNull()?.voltageMv ?: -1
            lastConnectVoltageMv = currentVoltage
            metrics = metrics.copy(
                activeDisplay = display,
                activeSinceMs = timestampMs,
                connectCount = metrics.connectCount + 1,
                rootCauseHint = "External display linked (${display.width}x${display.height} @ ${
                    String.format(Locale.US, "%.1f", display.refreshHz)
                } Hz). Watching link stability…",
                rootCauseSeverity = EventSeverity.OK
            )
            transitionListeners = listeners.toList()
        }
        recordEvent(
            category = EventCategory.DISPLAY,
            severity = EventSeverity.OK,
            tag = "HDMI+",
            title = "External display connected (#${display.displayId})",
            detail = "${display.name} • ${display.width}x${display.height} @ ${
                String.format(Locale.US, "%.1f", display.refreshHz)
            } Hz • ${display.state}",
            rawPayload = "displayId=${display.displayId}, name=${display.name}, modes=${display.modeCount}, state=${display.state}",
            timestampMs = timestampMs
        )
        mainHandler.post {
            for (l in transitionListeners) l.onLinkTransition(connected = true, rapidDrop = false)
        }
    }

    fun onDisplayChanged(display: DisplaySnapshot, timestampMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val current = metrics.activeDisplay
            if (current != null && current.displayId == display.displayId) {
                metrics = metrics.copy(activeDisplay = display)
            }
        }
        recordEvent(
            category = EventCategory.DISPLAY,
            severity = EventSeverity.INFO,
            tag = "MODE",
            title = "Display #${display.displayId} updated",
            detail = "${display.width}x${display.height} @ ${
                String.format(Locale.US, "%.1f", display.refreshHz)
            } Hz • state=${display.state}",
            rawPayload = "displayId=${display.displayId}, modes=${display.modeCount}, state=${display.state}",
            timestampMs = timestampMs
        )
    }

    fun onDisplayDisconnected(displayId: Int, timestampMs: Long = System.currentTimeMillis()) {
        val durationMs: Long
        val isRapidDrop: Boolean
        val transitionListeners: List<Listener>
        val hintText: String
        val hintSeverity: EventSeverity

        synchronized(lock) {
            durationMs = if (metrics.activeSinceMs > 0L) {
                (timestampMs - metrics.activeSinceMs).coerceAtLeast(0L)
            } else -1L
            isRapidDrop = durationMs in 0L..RAPID_FLAP_THRESHOLD_MS

            val curVoltage = powerSamples.lastOrNull()?.voltageMv ?: -1
            val vDropDuringLink = if (lastConnectVoltageMv > 0 && curVoltage > 0) {
                lastConnectVoltageMv - curVoltage
            } else 0

            val newShortest = when {
                durationMs < 0L -> metrics.shortestDropMs
                metrics.shortestDropMs < 0L -> durationMs
                else -> minOf(metrics.shortestDropMs, durationMs)
            }
            val newLongest = when {
                durationMs < 0L -> metrics.longestLinkMs
                metrics.longestLinkMs < 0L -> durationMs
                else -> maxOf(metrics.longestLinkMs, durationMs)
            }

            if (isRapidDrop) {
                hintText = when {
                    vDropDuringLink >= VOLTAGE_DROP_THRESHOLD_MV ->
                        "Rapid drop after ${durationMs}ms with ${vDropDuringLink}mV dip — suspect power brownout or unpowered HDMI adapter."
                    dpAltSnapshot.billboardDetected ->
                        "Rapid drop after ${durationMs}ms + USB Billboard detected — DP Alt Mode negotiation failed (check cable/adapter)."
                    else ->
                        "Rapid drop after ${durationMs}ms — suspect flaky SS lanes, E-marker mismatch, or HPD/EDID handshake failure."
                }
                hintSeverity = EventSeverity.DROP
            } else {
                hintText = "Display #$displayId detached after ${formatDuration(durationMs)}."
                hintSeverity = EventSeverity.WARN
            }

            metrics = metrics.copy(
                activeDisplay = if (metrics.activeDisplay?.displayId == displayId) null else metrics.activeDisplay,
                activeSinceMs = 0L,
                lastDurationMs = durationMs,
                shortestDropMs = newShortest,
                longestLinkMs = newLongest,
                disconnectCount = metrics.disconnectCount + 1,
                flapCount = metrics.flapCount + if (isRapidDrop) 1 else 0,
                rootCauseHint = hintText,
                rootCauseSeverity = hintSeverity
            )
            transitionListeners = listeners.toList()
        }

        recordEvent(
            category = EventCategory.DISPLAY,
            severity = if (isRapidDrop) EventSeverity.DROP else EventSeverity.WARN,
            tag = if (isRapidDrop) "FLAP" else "HDMI-",
            title = if (isRapidDrop) {
                "Immediate drop (#$displayId) after ${durationMs}ms"
            } else {
                "External display disconnected (#$displayId)"
            },
            detail = "Session duration: ${formatDuration(durationMs)}",
            rawPayload = "displayId=$displayId, durationMs=$durationMs, rapidDrop=$isRapidDrop",
            timestampMs = timestampMs
        )
        mainHandler.post {
            for (l in transitionListeners) l.onLinkTransition(connected = false, rapidDrop = isRapidDrop)
        }
    }

    fun recordUsbTransition(attached: Boolean, tag: String, title: String, detail: String, raw: String = "") {
        synchronized(lock) {
            metrics = if (attached) {
                metrics.copy(usbAttachCount = metrics.usbAttachCount + 1)
            } else {
                metrics.copy(usbDetachCount = metrics.usbDetachCount + 1)
            }
        }
        recordEvent(
            category = EventCategory.USB,
            severity = if (attached) EventSeverity.INFO else EventSeverity.WARN,
            tag = tag,
            title = title,
            detail = detail,
            rawPayload = raw
        )
    }

    fun recordPowerSample(sample: PowerSample) {
        var voltageDipMv = 0
        var prevV = -1
        synchronized(lock) {
            if (powerSamples.size >= MAX_POWER_SAMPLES) {
                powerSamples.removeFirst()
            }
            powerSamples.addLast(sample)
            if (lastVoltageMv > 0 && sample.voltageMv > 0) {
                val delta = lastVoltageMv - sample.voltageMv
                if (delta >= VOLTAGE_DROP_THRESHOLD_MV) {
                    voltageDipMv = delta
                    prevV = lastVoltageMv
                    metrics = metrics.copy(
                        powerDropCount = metrics.powerDropCount + 1,
                        rootCauseHint = "Battery rail dipped ${delta}mV (${prevV}→${sample.voltageMv}mV) — check external power draw.",
                        rootCauseSeverity = EventSeverity.WARN
                    )
                }
            }
            if (sample.voltageMv > 0) {
                lastVoltageMv = sample.voltageMv
            }
        }
        if (voltageDipMv > 0) {
            recordEvent(
                category = EventCategory.POWER,
                severity = EventSeverity.WARN,
                tag = "VDROP",
                title = "Voltage dip -${voltageDipMv}mV",
                detail = "${prevV}mV → ${sample.voltageMv}mV • ${sample.currentMa}mA • ${sample.plugType}",
                rawPayload = "prevMv=$prevV, nowMv=${sample.voltageMv}, currentMa=${sample.currentMa}, tempC=${sample.tempTenthsC / 10f}",
                timestampMs = sample.timestampMs
            )
        } else {
            scheduleNotify()
        }
    }

    fun updateDpAltSnapshot(snapshot: DpAltSnapshot) {
        val prev: DpAltSnapshot
        synchronized(lock) {
            prev = dpAltSnapshot
            dpAltSnapshot = snapshot
            if (snapshot.billboardDetected && !prev.billboardDetected) {
                metrics = metrics.copy(
                    rootCauseHint = "USB Billboard (0x11) enumerated — adapter could not enter DP Alt Mode.",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
        }
        if (prev.dpModeActive != snapshot.dpModeActive && prev.timestampMs != 0L) {
            recordEvent(
                category = EventCategory.DP_ALT,
                severity = if (snapshot.dpModeActive) EventSeverity.OK else EventSeverity.DROP,
                tag = "DPALT",
                title = if (snapshot.dpModeActive) "DP Alt Mode active (0xff01)" else "DP Alt Mode exited",
                detail = "role=${snapshot.dataRole}/${snapshot.powerRole} • orient=${snapshot.orientation} • drm=${snapshot.drmStatus}",
                rawPayload = "svids=${snapshot.altModeSvids}, drm=${snapshot.drmConnector}:${snapshot.drmStatus}, extcon=${snapshot.extconSummary}",
                timestampMs = snapshot.timestampMs
            )
        } else if (prev.billboardDetected != snapshot.billboardDetected && snapshot.billboardDetected) {
            recordEvent(
                category = EventCategory.DP_ALT,
                severity = EventSeverity.DROP,
                tag = "BBOARD",
                title = "USB Billboard device detected",
                detail = "Adapter fell back from DP Alt Mode negotiation.",
                rawPayload = snapshot.usbDevicesSummary,
                timestampMs = snapshot.timestampMs
            )
        } else {
            scheduleNotify()
        }
    }

    fun updateLogcatStatus(status: LogcatStatus) {
        synchronized(lock) {
            logcatStatus = status
            metrics = metrics.copy(logcatMatchedCount = status.matchedLines)
        }
        scheduleNotify()
    }

    fun updateStressStats(stats: StressStats) {
        synchronized(lock) {
            stressStats = stats
        }
        scheduleNotify()
    }

    fun updateDexState(state: String, isFailure: Boolean = false, reason: String = "") {
        synchronized(lock) {
            metrics = metrics.copy(
                dexState = state,
                dexFailCount = metrics.dexFailCount + if (isFailure) 1 else 0,
                lastDexReason = if (reason.isNotBlank()) reason else metrics.lastDexReason
            )
        }
        scheduleNotify()
    }

    private fun analyzeLogForHintsLocked(event: DiagnosticEvent) {
        if (event.category != EventCategory.LOGCAT && event.category != EventCategory.DEX) return
        val text = "${event.tag} ${event.title} ${event.detail}".lowercase(Locale.US)
        when {
            "hdcp" in text && ("fail" in text || "error" in text || "invalid" in text || "timeout" in text || "protected" in text) -> {
                metrics = metrics.copy(
                    dexFailCount = metrics.dexFailCount + 1,
                    lastDexReason = "HDCP handshake failed",
                    rootCauseHint = "HDCP handshake failed — cable, hub, or monitor failed encryption auth (common cause of DeX/HDMI drop loops).",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
            ("dex" in text || "desktopmode" in text || "[dms]" in text) && ("low" in text && ("battery" in text || "power" in text)) -> {
                metrics = metrics.copy(
                    dexState = "Blocked (Power)",
                    dexFailCount = metrics.dexFailCount + 1,
                    lastDexReason = "Low power / battery",
                    rootCauseHint = "Samsung DeX blocked or exited due to low battery/power — connect external PD power to your hub.",
                    rootCauseSeverity = EventSeverity.WARN
                )
            }
            ("dex" in text || "desktopmode" in text || "[dms]" in text) && ("overheat" in text || "thermal" in text || "high temp" in text) -> {
                metrics = metrics.copy(
                    dexState = "Exited (Thermal)",
                    dexFailCount = metrics.dexFailCount + 1,
                    lastDexReason = "Thermal / overheat guard",
                    rootCauseHint = "Samsung DeX exited due to thermal protection — let the S22 cool down before retrying.",
                    rootCauseSeverity = EventSeverity.WARN
                )
            }
            ("dex" in text || "desktopmode" in text || "[dms]" in text) && ("fail" in text || "unable" in text || "unsupported" in text || "error" in text || "not support" in text || "disconnecting desktop" in text) -> {
                val snippet = event.title.take(56)
                metrics = metrics.copy(
                    dexState = "Failed / Dropped",
                    dexFailCount = metrics.dexFailCount + 1,
                    lastDexReason = snippet,
                    rootCauseHint = "DeX failure detected: $snippet",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
            ("dex" in text || "desktopmode" in text) && ("isdesktopmode = true" in text || "desktop mode enabled" in text || "enter desktop" in text || "state=enabled" in text) -> {
                metrics = metrics.copy(
                    dexState = "Active",
                    lastDexReason = "Entered desktop mode"
                )
            }
            ("dex" in text || "desktopmode" in text) && ("isdesktopmode = false" in text || "desktop mode disabled" in text || "exit desktop" in text || "state=disabled" in text) -> {
                metrics = metrics.copy(
                    dexState = "Inactive",
                    lastDexReason = "Exited desktop mode"
                )
            }
            "hard reset" in text || "pd_reset" in text || ("pdic" in text && ("fail" in text || "reject" in text || "error" in text)) -> {
                metrics = metrics.copy(
                    rootCauseHint = "Logcat caught USB-PD hard reset / negotiation failure — test a direct cable or powered hub.",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
            "link training" in text && ("fail" in text || "error" in text || "timeout" in text) -> {
                metrics = metrics.copy(
                    rootCauseHint = "Logcat caught DP link training failure — 10Gbps extension or cable attenuation likely exceeds margin.",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
            "edid" in text && ("fail" in text || "invalid" in text || "timeout" in text || "error" in text) -> {
                metrics = metrics.copy(
                    rootCauseHint = "Logcat caught EDID read failure — monitor handshake or AUX channel issue.",
                    rootCauseSeverity = EventSeverity.WARN
                )
            }
            "hpd" in text && ("low" in text || "drop" in text || "irq" in text || "bounce" in text) -> {
                metrics = metrics.copy(
                    rootCauseHint = "Logcat caught HPD (Hot Plug Detect) drop — inspect connector seating and adapter firmware.",
                    rootCauseSeverity = EventSeverity.WARN
                )
            }
            ("ccic" in text || "typec" in text) && ("water" in text || "moisture" in text || "liquid" in text) -> {
                metrics = metrics.copy(
                    rootCauseHint = "Samsung CCIC moisture/liquid guard triggered — dry/clean USB-C port pins.",
                    rootCauseSeverity = EventSeverity.DROP
                )
            }
        }
    }

    fun getEvents(filter: LogFilter = LogFilter.ALL): List<DiagnosticEvent> {
        synchronized(lock) {
            return if (filter == LogFilter.ALL) {
                events.toList()
            } else {
                events.filter { filter.matches(it) }
            }
        }
    }

    fun getEventCount(): Int = synchronized(lock) { events.size }
    fun getPowerSamples(): List<PowerSample> = synchronized(lock) { powerSamples.toList() }
    fun getLatestPower(): PowerSample? = synchronized(lock) { powerSamples.lastOrNull() }
    fun getMetrics(): LinkMetrics = synchronized(lock) { metrics }
    fun getDpAltSnapshot(): DpAltSnapshot = synchronized(lock) { dpAltSnapshot }
    fun getLogcatStatus(): LogcatStatus = synchronized(lock) { logcatStatus }
    fun getStressStats(): StressStats = synchronized(lock) { stressStats }

    fun clearSession() {
        synchronized(lock) {
            events.clear()
            powerSamples.clear()
            val active = metrics.activeDisplay
            val activeSince = metrics.activeSinceMs
            metrics = LinkMetrics(
                activeDisplay = active,
                activeSinceMs = activeSince,
                rootCauseHint = "Session cleared in RAM. Monitoring continues…",
                rootCauseSeverity = EventSeverity.INFO
            )
            logcatStatus = logcatStatus.copy(matchedLines = 0, lastSignature = "None")
        }
        recordEvent(
            category = EventCategory.SYSTEM,
            severity = EventSeverity.INFO,
            tag = "RESET",
            title = "In-memory session history cleared",
            detail = "Zero disk writes — all monitors remain active."
        )
    }

    private fun scheduleNotify() {
        synchronized(lock) {
            if (!lastNotifyScheduled) {
                lastNotifyScheduled = true
                mainHandler.postDelayed(notifyRunnable, NOTIFY_THROTTLE_MS)
            }
        }
    }

    fun formatDuration(ms: Long): String {
        if (ms < 0L) return "—"
        if (ms < 1000L) return "${ms}ms"
        val sec = ms / 1000.0
        return if (sec < 60.0) {
            String.format(Locale.US, "%.2fs", sec)
        } else {
            val mins = (sec / 60).toInt()
            val remSec = (sec % 60).toInt()
            "${mins}m ${remSec}s"
        }
    }
}
