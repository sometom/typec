package com.example

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * Builds and updates the Diagnostics & Tools tab:
 * - DP Alt Mode / Type-C / DRM / Extcon / Billboard probe card
 * - Power & Thermal sparkline card
 * - HDMI Presentation stress test controls
 * - ADB READ_LOGS kernel stream setup & controls
 * - In-memory TXT / CSV export & share (zero disk writes)
 */
class DiagnosticsToolsView(
    private val context: Context,
    private val callbacks: Callbacks
) {

    interface Callbacks {
        fun onRefreshDpAlt()
        fun onToggleStressTest()
        fun onSelectStressPattern(pattern: StressPattern)
        fun onToggleAutoLaunchStress()
        fun onCopyAdbCommand()
        fun onToggleLogcat()
        fun onCheckLogcatPermission()
        fun onCopyTxt()
        fun onCopyCsv()
        fun onShareReport()
    }

    val scrollView: ScrollView

    // DP Alt Mode views
    private val dpAccessBadge: TextView
    private val dpStateVal: TextView
    private val dpRolesVal: TextView
    private val dpOrientModeVal: TextView
    private val dpSvidsVal: TextView
    private val dpDrmVal: TextView
    private val dpExtconVal: TextView
    private val dpUsbVal: TextView
    private val dpDexVal: TextView
    private val dpNoteView: TextView

    // Power views
    private val powerHeadline: TextView
    private val powerSubline: TextView
    private val powerSparkline: PowerSparklineView

    // Stress views
    private val stressToggleBtn: TextView
    private val stressAutoBtn: TextView
    private val stressStatsVal: TextView
    private val patternButtons = HashMap<StressPattern, TextView>()

    // ADB Logcat views
    private val adbPermBadge: TextView
    private val adbCmdView: TextView
    private val adbToggleBtn: TextView
    private val adbMetaView: TextView

    init {
        val gap = UiStyle.dp(context, 12)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiStyle.dp(context, 14)
            setPadding(pad, UiStyle.dp(context, 6), pad, UiStyle.dp(context, 24))
        }

        // === DP ALT MODE & TYPE-C CARD ===
        container.addView(UiStyle.makeSectionHeader(context, "DP Alt Mode & Type-C Probe (Read-Only)"))
        val dpCard = UiStyle.makeCard(context)

        val dpHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dpTitle = UiStyle.makeLabel(context, "Hardware Link Snapshot", sizeSp = 14f, color = UiStyle.TEXT_PRIMARY, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        dpAccessBadge = UiStyle.makeLabel(context, "CHECKING", sizeSp = 10f, color = UiStyle.ACCENT_WARN, mono = true, bold = true).apply {
            val hp = UiStyle.dp(context, 8)
            val vp = UiStyle.dp(context, 4)
            setPadding(hp, vp, hp, vp)
            background = UiStyle.pillBg(context, UiStyle.withAlpha(UiStyle.ACCENT_WARN, 32), UiStyle.ACCENT_WARN, 12)
        }
        dpHeaderRow.addView(dpTitle)
        dpHeaderRow.addView(dpAccessBadge)
        dpCard.addView(dpHeaderRow)
        dpCard.addView(UiStyle.makeDivider(context))

        val r1 = UiStyle.makeKeyValueRow(context, "Port State")
        dpStateVal = r1.second; dpCard.addView(r1.first)
        val r2 = UiStyle.makeKeyValueRow(context, "Data / Power")
        dpRolesVal = r2.second; dpCard.addView(r2.first)
        val r3 = UiStyle.makeKeyValueRow(context, "Orient / Mode")
        dpOrientModeVal = r3.second; dpCard.addView(r3.first)
        val r4 = UiStyle.makeKeyValueRow(context, "Alt SVIDs")
        dpSvidsVal = r4.second; dpCard.addView(r4.first)
        val r5 = UiStyle.makeKeyValueRow(context, "DRM Output")
        dpDrmVal = r5.second; dpCard.addView(r5.first)
        val r6 = UiStyle.makeKeyValueRow(context, "Extcon")
        dpExtconVal = r6.second; dpCard.addView(r6.first)
        val r7 = UiStyle.makeKeyValueRow(context, "USB Devices")
        dpUsbVal = r7.second; dpCard.addView(r7.first)
        val r8 = UiStyle.makeKeyValueRow(context, "Samsung DeX")
        dpDexVal = r8.second; dpCard.addView(r8.first)

        dpNoteView = UiStyle.makeLabel(context, "", sizeSp = 11f, color = UiStyle.TEXT_SECONDARY).apply {
            setPadding(0, UiStyle.dp(context, 8), 0, UiStyle.dp(context, 10))
        }
        dpCard.addView(dpNoteView)

        val refreshBtn = UiStyle.makeButton(context, "Probe Now", tag = "Refresh DP Alt Mode probe") {
            callbacks.onRefreshDpAlt()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        dpCard.addView(refreshBtn)
        container.addView(dpCard, cardLp(gap))

        // === POWER & THERMAL SPARKLINE CARD ===
        container.addView(UiStyle.makeSectionHeader(context, "Power & Brownout Stability"))
        val powerCard = UiStyle.makeCard(context)
        powerHeadline = UiStyle.makeLabel(context, "— mV  •  — mA", sizeSp = 16f, color = UiStyle.TEXT_PRIMARY, mono = true, bold = true)
        powerSubline = UiStyle.makeLabel(context, "Battery • —°C • —%", sizeSp = 11.5f, color = UiStyle.TEXT_SECONDARY, mono = true).apply {
            setPadding(0, UiStyle.dp(context, 3), 0, UiStyle.dp(context, 10))
        }
        powerSparkline = PowerSparklineView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiStyle.dp(context, 128)
            )
            background = UiStyle.cardBg(context, UiStyle.BG_STRIP, UiStyle.BORDER, 10)
        }
        val legendRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyle.dp(context, 8), 0, 0)
        }
        legendRow.addView(UiStyle.makeLabel(context, "● Voltage (mV)   ", sizeSp = 10.5f, color = UiStyle.ACCENT_OK, mono = true))
        legendRow.addView(UiStyle.makeLabel(context, "● Current (mA)", sizeSp = 10.5f, color = UiStyle.ACCENT_INFO, mono = true))
        powerCard.addView(powerHeadline)
        powerCard.addView(powerSubline)
        powerCard.addView(powerSparkline)
        powerCard.addView(legendRow)
        container.addView(powerCard, cardLp(gap))

        // === HDMI STRESS TEST CARD ===
        container.addView(UiStyle.makeSectionHeader(context, "External HDMI Presentation Stress Test"))
        val stressCard = UiStyle.makeCard(context)
        stressStatsVal = UiStyle.makeLabel(
            context,
            "Idle — connect an HDMI/DP monitor to launch test patterns.",
            sizeSp = 11.5f,
            color = UiStyle.TEXT_SECONDARY,
            mono = true
        ).apply {
            setPadding(0, 0, 0, UiStyle.dp(context, 10))
        }
        stressCard.addView(stressStatsVal)

        val patternRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyle.dp(context, 8)
            }
        }
        val patternRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyle.dp(context, 10)
            }
        }

        val patterns = StressPattern.values()
        patterns.forEachIndexed { idx, p ->
            val btn = UiStyle.makeButton(context, p.label, tag = "Pattern ${p.label}") {
                callbacks.onSelectStressPattern(p)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx % 2 == 0) rightMargin = UiStyle.dp(context, 8)
                }
            }
            patternButtons[p] = btn
            if (idx < 2) patternRow1.addView(btn) else patternRow2.addView(btn)
        }
        stressCard.addView(patternRow1)
        stressCard.addView(patternRow2)

        val stressBtnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        stressToggleBtn = UiStyle.makeButton(
            context,
            "Launch Stress",
            accent = UiStyle.withAlpha(UiStyle.ACCENT_OK, 34),
            textColor = UiStyle.ACCENT_OK,
            strokeColor = UiStyle.ACCENT_OK,
            tag = "Launch or stop HDMI stress test"
        ) { callbacks.onToggleStressTest() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }
        stressAutoBtn = UiStyle.makeButton(
            context,
            "Auto-Launch: OFF",
            tag = "Toggle auto launch stress test on connect"
        ) { callbacks.onToggleAutoLaunchStress() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        stressBtnRow.addView(stressToggleBtn)
        stressBtnRow.addView(stressAutoBtn)
        stressCard.addView(stressBtnRow)
        container.addView(stressCard, cardLp(gap))

        // === ADB READ_LOGS CARD ===
        container.addView(UiStyle.makeSectionHeader(context, "Optional ADB Kernel Logcat (secdp / ccic / pdic)"))
        val adbCard = UiStyle.makeCard(context)

        val adbHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val adbTitle = UiStyle.makeLabel(context, "READ_LOGS Permission", sizeSp = 13.5f, color = UiStyle.TEXT_PRIMARY, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        adbPermBadge = UiStyle.makeLabel(context, "NOT GRANTED", sizeSp = 10f, color = UiStyle.ACCENT_WARN, mono = true, bold = true).apply {
            val hp = UiStyle.dp(context, 8)
            val vp = UiStyle.dp(context, 4)
            setPadding(hp, vp, hp, vp)
            background = UiStyle.pillBg(context, UiStyle.withAlpha(UiStyle.ACCENT_WARN, 32), UiStyle.ACCENT_WARN, 12)
        }
        adbHeader.addView(adbTitle)
        adbHeader.addView(adbPermBadge)
        adbCard.addView(adbHeader)

        adbCmdView = UiStyle.makeLabel(
            context,
            LogcatMonitor.buildGrantCommand(context.packageName),
            sizeSp = 11f,
            color = UiStyle.ACCENT_INFO,
            mono = true
        ).apply {
            val p = UiStyle.dp(context, 10)
            setPadding(p, p, p, p)
            background = UiStyle.cardBg(context, UiStyle.BG_STRIP, UiStyle.BORDER, 8)
            setTextIsSelectable(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = UiStyle.dp(context, 10)
                bottomMargin = UiStyle.dp(context, 8)
            }
        }
        adbCard.addView(adbCmdView)

        adbMetaView = UiStyle.makeLabel(
            context,
            "Run the command above from Linux (see README.md) to capture Samsung S22 secdp, ccic, pdic & extcon drops live.",
            sizeSp = 11f,
            color = UiStyle.TEXT_SECONDARY
        ).apply {
            setPadding(0, 0, 0, UiStyle.dp(context, 10))
        }
        adbCard.addView(adbMetaView)

        val adbBtns = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val copyCmdBtn = UiStyle.makeButton(context, "Copy CMD", tag = "Copy ADB command") {
            callbacks.onCopyAdbCommand()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }
        val recheckBtn = UiStyle.makeButton(context, "Recheck", tag = "Recheck READ_LOGS permission") {
            callbacks.onCheckLogcatPermission()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }
        adbToggleBtn = UiStyle.makeButton(
            context,
            "Start Logcat",
            accent = UiStyle.withAlpha(UiStyle.ACCENT_INFO, 34),
            textColor = UiStyle.ACCENT_INFO,
            strokeColor = UiStyle.ACCENT_INFO,
            tag = "Start or stop ADB logcat stream"
        ) { callbacks.onToggleLogcat() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f)
        }
        adbBtns.addView(copyCmdBtn)
        adbBtns.addView(recheckBtn)
        adbBtns.addView(adbToggleBtn)
        adbCard.addView(adbBtns)
        container.addView(adbCard, cardLp(gap))

        // === IN-MEMORY EXPORT CARD ===
        container.addView(UiStyle.makeSectionHeader(context, "In-Memory Report Export (Zero Disk Writes)"))
        val exportCard = UiStyle.makeCard(context)
        exportCard.addView(
            UiStyle.makeLabel(
                context,
                "Reports are generated strictly in RAM and exported via Clipboard or inline Share intent. No files or preferences are ever written to storage.",
                sizeSp = 11.5f,
                color = UiStyle.TEXT_SECONDARY
            ).apply {
                setPadding(0, 0, 0, UiStyle.dp(context, 10))
            }
        )
        val exportRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val copyTxtBtn = UiStyle.makeButton(context, "Copy TXT", tag = "Copy TXT report") {
            callbacks.onCopyTxt()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }
        val copyCsvBtn = UiStyle.makeButton(context, "Copy CSV", tag = "Copy CSV report") {
            callbacks.onCopyCsv()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }
        val shareBtn = UiStyle.makeButton(
            context,
            "Share",
            accent = UiStyle.withAlpha(UiStyle.ACCENT_INFO, 34),
            textColor = UiStyle.ACCENT_INFO,
            strokeColor = UiStyle.ACCENT_INFO,
            tag = "Share report"
        ) { callbacks.onShareReport() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        exportRow.addView(copyTxtBtn)
        exportRow.addView(copyCsvBtn)
        exportRow.addView(shareBtn)
        exportCard.addView(exportRow)
        container.addView(exportCard, cardLp(0))

        scrollView = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(container)
        }
    }

    fun render(store: DiagnosticStore) {
        val dp = store.getDpAltSnapshot()
        val accessColor = when (dp.probeAccess) {
            ProbeAccess.LIVE -> UiStyle.ACCENT_OK
            ProbeAccess.PARTIAL -> UiStyle.ACCENT_WARN
            ProbeAccess.SELINUX_RESTRICTED -> UiStyle.ACCENT_WARN
        }
        dpAccessBadge.text = dp.probeAccess.label.uppercase(Locale.US)
        dpAccessBadge.setTextColor(accessColor)
        dpAccessBadge.background = UiStyle.pillBg(context, UiStyle.withAlpha(accessColor, 32), accessColor, 12)

        dpStateVal.text = dp.portState
        dpStateVal.setTextColor(
            when {
                dp.dpModeActive -> UiStyle.ACCENT_OK
                dp.billboardDetected -> UiStyle.ACCENT_DROP
                else -> UiStyle.TEXT_PRIMARY
            }
        )
        dpRolesVal.text = "${dp.dataRole} / ${dp.powerRole}"
        dpOrientModeVal.text = "${dp.orientation} / ${dp.powerMode}"
        dpSvidsVal.text = dp.altModeSvids
        dpDrmVal.text = "${dp.drmConnector} (${dp.drmStatus})"
        dpExtconVal.text = dp.extconSummary
        dpUsbVal.text = dp.usbDevicesSummary
        dpUsbVal.setTextColor(if (dp.billboardDetected) UiStyle.ACCENT_DROP else UiStyle.TEXT_PRIMARY)
        val m = store.getMetrics()
        dpDexVal.text = if (m.dexFailCount > 0) {
            "${m.dexState} (${m.dexFailCount} fails)"
        } else {
            m.dexState
        }
        dpDexVal.setTextColor(
            when {
                m.dexFailCount > 0 && m.dexState.contains("Fail", ignoreCase = true) -> UiStyle.ACCENT_DROP
                m.dexState == "Active" -> UiStyle.ACCENT_OK
                m.dexFailCount > 0 -> UiStyle.ACCENT_WARN
                else -> UiStyle.TEXT_PRIMARY
            }
        )
        dpNoteView.text = dp.note

        // Power
        val power = store.getLatestPower()
        if (power != null) {
            powerHeadline.text = "${power.voltageMv} mV  •  ${power.currentMa} mA"
            val tempC = String.format(Locale.US, "%.1f", power.tempTenthsC / 10f)
            val charge = if (power.isCharging) "Charging" else "Discharging"
            powerSubline.text = "${power.plugType} ($charge) • $tempC°C • ${power.levelPct}%"
        }
        powerSparkline.setSamples(store.getPowerSamples())

        // Stress
        val stress = store.getStressStats()
        for ((pattern, btn) in patternButtons) {
            val active = stress.pattern == pattern
            if (active) {
                btn.background = UiStyle.rippleBg(context, UiStyle.withAlpha(UiStyle.ACCENT_OK, 34), UiStyle.ACCENT_OK, 10)
                btn.setTextColor(UiStyle.ACCENT_OK)
            } else {
                btn.background = UiStyle.rippleBg(context, UiStyle.BG_STRIP, UiStyle.BORDER, 10)
                btn.setTextColor(UiStyle.TEXT_SECONDARY)
            }
        }
        stressToggleBtn.text = if (stress.isActive) "Stop Stress" else "Launch Stress"
        val toggleColor = if (stress.isActive) UiStyle.ACCENT_DROP else UiStyle.ACCENT_OK
        stressToggleBtn.setTextColor(toggleColor)
        stressToggleBtn.background = UiStyle.rippleBg(context, UiStyle.withAlpha(toggleColor, 34), toggleColor, 10)

        stressAutoBtn.text = if (stress.autoLaunchOnConnect) "Auto-Launch: ON" else "Auto-Launch: OFF"
        val autoColor = if (stress.autoLaunchOnConnect) UiStyle.ACCENT_INFO else UiStyle.TEXT_SECONDARY
        stressAutoBtn.setTextColor(autoColor)
        stressAutoBtn.background = UiStyle.rippleBg(
            context,
            if (stress.autoLaunchOnConnect) UiStyle.withAlpha(UiStyle.ACCENT_INFO, 28) else UiStyle.BG_ELEVATED,
            if (stress.autoLaunchOnConnect) UiStyle.ACCENT_INFO else UiStyle.BORDER_STRONG,
            10
        )

        stressStatsVal.text = if (stress.isActive) {
            "ACTIVE (${stress.pattern.label}) • ${String.format(Locale.US, "%.1f", stress.fps)} FPS • ${stress.frameCount} frames • ${stress.frameStalls} stalls • max gap ${stress.maxFrameGapMs}ms"
        } else {
            val hasDisplay = store.getMetrics().activeDisplay != null
            if (hasDisplay) {
                "External monitor ready — tap Launch Stress to run ${stress.pattern.label} (${stress.pattern.subtitle})."
            } else {
                "No external display detected. Enable Auto-Launch to start immediately on HDMI plug-in."
            }
        }

        // ADB Logcat
        val lcat = store.getLogcatStatus()
        val permColor = if (lcat.permissionGranted) UiStyle.ACCENT_OK else UiStyle.ACCENT_WARN
        adbPermBadge.text = if (lcat.permissionGranted) "GRANTED" else "NOT GRANTED"
        adbPermBadge.setTextColor(permColor)
        adbPermBadge.background = UiStyle.pillBg(context, UiStyle.withAlpha(permColor, 32), permColor, 12)

        adbToggleBtn.text = if (lcat.isRunning) "Stop Logcat" else "Start Logcat"
        val lcatColor = if (lcat.isRunning) UiStyle.ACCENT_DROP else UiStyle.ACCENT_INFO
        adbToggleBtn.setTextColor(lcatColor)
        adbToggleBtn.background = UiStyle.rippleBg(context, UiStyle.withAlpha(lcatColor, 34), lcatColor, 10)

        adbMetaView.text = when {
            lcat.errorMessage.isNotBlank() -> lcat.errorMessage
            lcat.isRunning -> "Streaming read-only • ${lcat.matchedLines} matches • last: ${lcat.lastSignature}"
            lcat.permissionGranted -> "Permission granted. Tap Start Logcat to monitor secdp, ccic, pdic, extcon, DisplayManager, DeX & HDCP."
            else -> "Run the command above from Linux (see README.md) to capture S22 secdp, ccic, pdic, DeX & HDCP drops live."
        }
    }

    private fun cardLp(bottomDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = bottomDp
        }
}
