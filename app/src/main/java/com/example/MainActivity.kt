package com.example

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * PortPulse — Pure Android SDK, zero-dependency, zero-disk-write USB-C / DP Alt Mode / HDMI diagnostic monitor.
 */
class MainActivity : Activity(), DiagnosticStore.Listener {

    private lateinit var store: DiagnosticStore
    private lateinit var hardwareMonitor: HardwareMonitor
    private lateinit var logcatMonitor: LogcatMonitor
    private lateinit var logAdapter: EventLogAdapter
    private lateinit var toolsView: DiagnosticsToolsView

    private val uiHandler = Handler(Looper.getMainLooper())
    private var stressPresentation: HdmiStressPresentation? = null

    private var currentFilter = LogFilter.ALL
    private var autoFollow = true
    private var showingToolsTab = false
    private var selectedPattern = StressPattern.SYNC_BAR
    private var autoLaunchStress = false
    private var pulseAnimator: ObjectAnimator? = null

    // View references
    private lateinit var rootLayout: LinearLayout
    private lateinit var livePulseDot: View
    private lateinit var tabLiveBtn: TextView
    private lateinit var tabToolsBtn: TextView
    private lateinit var liveContainer: LinearLayout
    private lateinit var toolsContainer: FrameLayout

    private lateinit var statusDot: View
    private lateinit var statusHeadline: TextView
    private lateinit var statusSubline: TextView
    private lateinit var hintStrip: TextView
    private lateinit var statConnects: TextView
    private lateinit var statFlaps: TextView
    private lateinit var statShortest: TextView
    private lateinit var statVoltDips: TextView

    private lateinit var countLabel: TextView
    private lateinit var followBtn: TextView
    private lateinit var logListView: ListView
    private lateinit var emptyLogView: TextView
    private val filterChips = HashMap<LogFilter, TextView>()

    private val liveTimerRunnable = object : Runnable {
        override fun run() {
            updateHeroTimerOnly()
            uiHandler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge-to-edge dark hardware lab chrome
        window.statusBarColor = UiStyle.BG_CANVAS
        window.navigationBarColor = UiStyle.BG_CANVAS
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        }

        store = DiagnosticStore()
        store.addListener(this)

        logcatMonitor = LogcatMonitor(this, store)
        hardwareMonitor = HardwareMonitor(this, store) { externalDisplay ->
            handleExternalDisplayChange(externalDisplay)
        }

        buildUi()
        setContentView(rootLayout)
        applyInsets()
        startPulseAnimation()

        logcatMonitor.refreshStatus()
        hardwareMonitor.start()
        renderAll()
        uiHandler.post(liveTimerRunnable)
    }

    override fun onResume() {
        super.onResume()
        logcatMonitor.refreshStatus()
        hardwareMonitor.refreshDpAltNow()
        renderAll()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(liveTimerRunnable)
        pulseAnimator?.cancel()
        stopStressTest()
        logcatMonitor.stop()
        hardwareMonitor.stop()
        store.removeListener(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (showingToolsTab) {
            switchTab(showTools = false)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onStoreUpdated() {
        renderAll()
    }

    override fun onLinkTransition(connected: Boolean, rapidDrop: Boolean) {
        triggerHaptic(if (rapidDrop) 90L else 28L)
    }

    private fun buildUi() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiStyle.BG_CANVAS)
        }

        // Top Header Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hp = UiStyle.dp(this@MainActivity, 14)
            setPadding(hp, UiStyle.dp(this@MainActivity, 10), hp, UiStyle.dp(this@MainActivity, 6))
        }

        livePulseDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                UiStyle.dp(this@MainActivity, 8),
                UiStyle.dp(this@MainActivity, 8)
            ).apply { rightMargin = UiStyle.dp(this@MainActivity, 8) }
            background = UiStyle.pillBg(this@MainActivity, UiStyle.ACCENT_OK, radiusDp = 8)
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(
            UiStyle.makeLabel(this, "PortPulse", sizeSp = 18f, color = UiStyle.TEXT_PRIMARY, bold = true)
        )
        titleCol.addView(
            UiStyle.makeLabel(this, "USB-C • DP Alt • RAM only", sizeSp = 10.5f, color = UiStyle.TEXT_MUTED, mono = true)
        )

        val ramBadge = UiStyle.makeLabel(
            this,
            "0 DISK WRITES",
            sizeSp = 9.5f,
            color = UiStyle.ACCENT_OK,
            mono = true,
            bold = true
        ).apply {
            val hp = UiStyle.dp(this@MainActivity, 8)
            val vp = UiStyle.dp(this@MainActivity, 4)
            setPadding(hp, vp, hp, vp)
            background = UiStyle.pillBg(this@MainActivity, UiStyle.withAlpha(UiStyle.ACCENT_OK, 26), UiStyle.withAlpha(UiStyle.ACCENT_OK, 100), 12)
        }

        header.addView(livePulseDot)
        header.addView(titleCol)
        header.addView(ramBadge)
        rootLayout.addView(header)

        // Two-tab minimal switcher
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val hp = UiStyle.dp(this@MainActivity, 14)
            setPadding(hp, UiStyle.dp(this@MainActivity, 4), hp, UiStyle.dp(this@MainActivity, 8))
        }
        tabLiveBtn = UiStyle.makeButton(this, "Live & History", tag = "Live and History tab") {
            switchTab(showTools = false)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(this@MainActivity, 8)
            }
        }
        tabToolsBtn = UiStyle.makeButton(this, "DP Alt & Tools", tag = "DP Alt and Tools tab") {
            switchTab(showTools = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabBar.addView(tabLiveBtn)
        tabBar.addView(tabToolsBtn)
        rootLayout.addView(tabBar)

        // Main content area
        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        liveContainer = buildLiveHistoryPane()
        toolsView = DiagnosticsToolsView(this, createToolsCallbacks())
        toolsContainer = FrameLayout(this).apply {
            visibility = View.GONE
            addView(toolsView.scrollView)
        }

        contentFrame.addView(liveContainer)
        contentFrame.addView(toolsContainer)
        rootLayout.addView(contentFrame)

        updateTabStyles()
    }

    private fun buildLiveHistoryPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Hero Status Card
        val heroWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hp = UiStyle.dp(this@MainActivity, 14)
            setPadding(hp, UiStyle.dp(this@MainActivity, 2), hp, UiStyle.dp(this@MainActivity, 8))
        }
        val heroCard = UiStyle.makeCard(this, paddingDp = 12)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                UiStyle.dp(this@MainActivity, 10),
                UiStyle.dp(this@MainActivity, 10)
            ).apply { rightMargin = UiStyle.dp(this@MainActivity, 10) }
            background = UiStyle.pillBg(this@MainActivity, UiStyle.TEXT_MUTED, radiusDp = 10)
        }
        val statusTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusHeadline = UiStyle.makeLabel(this, "NO EXTERNAL DISPLAY", sizeSp = 14f, color = UiStyle.TEXT_PRIMARY, mono = true, bold = true)
        statusSubline = UiStyle.makeLabel(this, "Plug in USB-C to HDMI cable to monitor drops", sizeSp = 11.5f, color = UiStyle.TEXT_SECONDARY, mono = true).apply {
            setPadding(0, UiStyle.dp(this@MainActivity, 2), 0, 0)
        }
        statusTextCol.addView(statusHeadline)
        statusTextCol.addView(statusSubline)
        statusRow.addView(statusDot)
        statusRow.addView(statusTextCol)
        heroCard.addView(statusRow)

        // 4 compact metric tiles
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyle.dp(this@MainActivity, 10), 0, UiStyle.dp(this@MainActivity, 8))
        }
        val s1 = makeMetricTile("LINKS"); statConnects = s1.second; statsRow.addView(s1.first)
        val s2 = makeMetricTile("FLAPS <3s"); statFlaps = s2.second; statsRow.addView(s2.first)
        val s3 = makeMetricTile("SHORTEST"); statShortest = s3.second; statsRow.addView(s3.first)
        val s4 = makeMetricTile("V-DIPS"); statVoltDips = s4.second; statsRow.addView(s4.first)
        heroCard.addView(statsRow)

        hintStrip = UiStyle.makeLabel(
            this,
            "Waiting for USB-C or HDMI link activity…",
            sizeSp = 11f,
            color = UiStyle.ACCENT_INFO
        ).apply {
            val hp = UiStyle.dp(this@MainActivity, 10)
            val vp = UiStyle.dp(this@MainActivity, 7)
            setPadding(hp, vp, hp, vp)
            background = UiStyle.cardBg(this@MainActivity, UiStyle.BG_STRIP, UiStyle.BORDER, 8)
        }
        heroCard.addView(hintStrip)
        heroWrap.addView(heroCard)
        pane.addView(heroWrap)

        // Horizontal scrollable filter chips
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            val hp = UiStyle.dp(this@MainActivity, 14)
            setPadding(hp, 0, hp, 0)
            clipToPadding = false
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (filter in LogFilter.values()) {
            val chip = UiStyle.makeChip(
                this,
                filter.label,
                selected = filter == currentFilter,
                accent = if (filter == LogFilter.DROP) UiStyle.ACCENT_DROP else UiStyle.ACCENT_INFO
            ) {
                currentFilter = filter
                updateFilterChipStyles()
                renderEventList()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = UiStyle.dp(this@MainActivity, 6) }
            }
            filterChips[filter] = chip
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        pane.addView(chipScroll)

        // Compact history action bar
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hp = UiStyle.dp(this@MainActivity, 14)
            setPadding(hp, UiStyle.dp(this@MainActivity, 4), hp, UiStyle.dp(this@MainActivity, 4))
        }
        countLabel = UiStyle.makeLabel(this, "0 events", sizeSp = 11f, color = UiStyle.TEXT_MUTED, mono = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        followBtn = UiStyle.makeButton(this, "Follow: ON", tag = "Toggle auto scroll") {
            autoFollow = !autoFollow
            updateFollowButton()
            if (autoFollow) scrollListToBottom()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = UiStyle.dp(this@MainActivity, 6) }
        }
        val shareBtn = UiStyle.makeButton(this, "Share", tag = "Share diagnostic report") {
            shareReport()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = UiStyle.dp(this@MainActivity, 6) }
        }
        val clearBtn = UiStyle.makeButton(
            this,
            "Clear",
            accent = UiStyle.BG_STRIP,
            textColor = UiStyle.TEXT_SECONDARY,
            tag = "Clear session history"
        ) { confirmClearSession() }

        actionBar.addView(countLabel)
        actionBar.addView(followBtn)
        actionBar.addView(shareBtn)
        actionBar.addView(clearBtn)
        pane.addView(actionBar)

        // Hairline separator above scrollable history
        pane.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiStyle.dp(this@MainActivity, 1).coerceAtLeast(1)
            )
            setBackgroundColor(UiStyle.BORDER)
        })

        // Scrollable event history list
        val listFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        logAdapter = EventLogAdapter(this)
        logListView = ListView(this).apply {
            adapter = logAdapter
            divider = android.graphics.drawable.ColorDrawable(UiStyle.BORDER)
            dividerHeight = UiStyle.dp(this@MainActivity, 1).coerceAtLeast(1)
            isFastScrollEnabled = true
            setOnItemClickListener { _, _, pos, _ ->
                if (pos in 0 until logAdapter.count) {
                    showEventDetailDialog(logAdapter.getItem(pos))
                }
            }
        }
        emptyLogView = UiStyle.makeLabel(
            this,
            "No matching events yet.\nPlug in your USB-C / HDMI cable or switch filter.",
            sizeSp = 12.5f,
            color = UiStyle.TEXT_MUTED
        ).apply {
            gravity = Gravity.CENTER
            val p = UiStyle.dp(this@MainActivity, 28)
            setPadding(p, p, p, p)
        }
        listFrame.addView(logListView)
        listFrame.addView(emptyLogView)
        pane.addView(listFrame)

        updateFollowButton()
        return pane
    }

    private fun makeMetricTile(label: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.cardBg(this@MainActivity, UiStyle.BG_STRIP, UiStyle.BORDER, 8)
            val p = UiStyle.dp(this@MainActivity, 8)
            setPadding(p, UiStyle.dp(this@MainActivity, 6), p, UiStyle.dp(this@MainActivity, 6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = UiStyle.dp(this@MainActivity, 6)
            }
        }
        val lbl = UiStyle.makeLabel(this, label, sizeSp = 9.5f, color = UiStyle.TEXT_MUTED, mono = true)
        val valView = UiStyle.makeLabel(this, "0", sizeSp = 13.5f, color = UiStyle.TEXT_PRIMARY, mono = true, bold = true).apply {
            setPadding(0, UiStyle.dp(this@MainActivity, 2), 0, 0)
        }
        box.addView(lbl)
        box.addView(valView)
        return Pair(box, valView)
    }

    private fun switchTab(showTools: Boolean) {
        showingToolsTab = showTools
        liveContainer.visibility = if (showTools) View.GONE else View.VISIBLE
        toolsContainer.visibility = if (showTools) View.VISIBLE else View.GONE
        updateTabStyles()
        if (showTools) {
            logcatMonitor.refreshStatus()
            toolsView.render(store)
        }
    }

    private fun updateTabStyles() {
        val activeBg = UiStyle.withAlpha(UiStyle.ACCENT_OK, 34)
        if (!showingToolsTab) {
            tabLiveBtn.background = UiStyle.rippleBg(this, activeBg, UiStyle.ACCENT_OK, 10)
            tabLiveBtn.setTextColor(UiStyle.ACCENT_OK)
            tabToolsBtn.background = UiStyle.rippleBg(this, UiStyle.BG_CARD, UiStyle.BORDER, 10)
            tabToolsBtn.setTextColor(UiStyle.TEXT_SECONDARY)
        } else {
            tabToolsBtn.background = UiStyle.rippleBg(this, activeBg, UiStyle.ACCENT_OK, 10)
            tabToolsBtn.setTextColor(UiStyle.ACCENT_OK)
            tabLiveBtn.background = UiStyle.rippleBg(this, UiStyle.BG_CARD, UiStyle.BORDER, 10)
            tabLiveBtn.setTextColor(UiStyle.TEXT_SECONDARY)
        }
    }

    private fun updateFilterChipStyles() {
        for ((filter, chip) in filterChips) {
            val accent = when (filter) {
                LogFilter.DROP -> UiStyle.ACCENT_DROP
                LogFilter.DEX -> UiStyle.categoryColor(EventCategory.DEX)
                else -> UiStyle.ACCENT_INFO
            }
            UiStyle.updateChipStyle(chip, this, filter == currentFilter, accent)
        }
    }

    private fun updateFollowButton() {
        followBtn.text = if (autoFollow) "Follow: ON" else "Paused"
        val color = if (autoFollow) UiStyle.ACCENT_OK else UiStyle.ACCENT_WARN
        followBtn.setTextColor(color)
        followBtn.background = UiStyle.rippleBg(this, UiStyle.withAlpha(color, 28), color, 10)
    }

    private fun renderAll() {
        val metrics = store.getMetrics()
        val disp = metrics.activeDisplay

        if (disp != null) {
            statusDot.background = UiStyle.pillBg(this, UiStyle.ACCENT_OK, radiusDp = 10)
            statusHeadline.text = "LINKED • ${disp.width}x${disp.height} @ ${String.format(Locale.US, "%.1f", disp.refreshHz)}Hz"
            statusHeadline.setTextColor(UiStyle.ACCENT_OK)
        } else {
            val dotColor = if (metrics.flapCount > 0) UiStyle.ACCENT_DROP else UiStyle.TEXT_MUTED
            statusDot.background = UiStyle.pillBg(this, dotColor, radiusDp = 10)
            statusHeadline.text = if (metrics.flapCount > 0) {
                "DISCONNECTED (${metrics.flapCount} FLAPS)"
            } else {
                "NO EXTERNAL DISPLAY"
            }
            statusHeadline.setTextColor(if (metrics.flapCount > 0) UiStyle.ACCENT_DROP else UiStyle.TEXT_PRIMARY)
        }
        updateHeroTimerOnly()

        statConnects.text = metrics.connectCount.toString()
        statFlaps.text = metrics.flapCount.toString()
        statFlaps.setTextColor(if (metrics.flapCount > 0) UiStyle.ACCENT_DROP else UiStyle.TEXT_PRIMARY)
        statShortest.text = store.formatDuration(metrics.shortestDropMs)
        statVoltDips.text = metrics.powerDropCount.toString()
        statVoltDips.setTextColor(if (metrics.powerDropCount > 0) UiStyle.ACCENT_WARN else UiStyle.TEXT_PRIMARY)

        val hintColor = UiStyle.severityColor(metrics.rootCauseSeverity)
        hintStrip.text = metrics.rootCauseHint
        hintStrip.setTextColor(hintColor)
        hintStrip.background = UiStyle.cardBg(this, UiStyle.withAlpha(hintColor, 20), UiStyle.withAlpha(hintColor, 95), 8)

        renderEventList()
        toolsView.render(store)
    }

    private fun updateHeroTimerOnly() {
        val metrics = store.getMetrics()
        val disp = metrics.activeDisplay
        statusSubline.text = if (disp != null && metrics.activeSinceMs > 0L) {
            val up = System.currentTimeMillis() - metrics.activeSinceMs
            "${disp.name} • Up ${store.formatDuration(up)}"
        } else if (metrics.lastDurationMs >= 0L) {
            "Last link lasted ${store.formatDuration(metrics.lastDurationMs)} • Longest ${store.formatDuration(metrics.longestLinkMs)}"
        } else {
            val p = store.getLatestPower()
            if (p != null) {
                "Ready • ${p.voltageMv}mV • ${p.currentMa}mA • ${p.plugType}"
            } else {
                "Plug in USB-C to HDMI cable to monitor drops"
            }
        }
    }

    private fun renderEventList() {
        val filtered = store.getEvents(currentFilter)
        val total = store.getEventCount()
        countLabel.text = if (currentFilter == LogFilter.ALL) {
            "$total events"
        } else {
            "${filtered.size} / $total"
        }

        val prevIndex = logListView.firstVisiblePosition
        val prevTop = logListView.getChildAt(0)?.top ?: 0

        logAdapter.submitList(filtered)
        emptyLogView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE

        if (autoFollow && filtered.isNotEmpty()) {
            scrollListToBottom()
        } else if (prevIndex < filtered.size) {
            logListView.setSelectionFromTop(prevIndex, prevTop)
        }
    }

    private fun scrollListToBottom() {
        val last = logAdapter.count - 1
        if (last >= 0) {
            logListView.setSelection(last)
        }
    }

    private fun showEventDetailDialog(event: DiagnosticEvent) {
        val msg = buildString {
            appendLine("Time: ${ReportExporter.formatTime(event.timestampMs)}")
            appendLine("Category: ${event.category.label}  |  Severity: ${event.severity.label}")
            appendLine("Tag: ${event.tag}")
            appendLine()
            appendLine(event.title)
            if (event.detail.isNotBlank()) {
                appendLine()
                appendLine(event.detail)
            }
            if (event.rawPayload.isNotBlank()) {
                appendLine()
                appendLine("Raw:")
                append(event.rawPayload)
            }
        }

        val textView = TextView(this).apply {
            text = msg
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(UiStyle.TEXT_PRIMARY)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            val p = UiStyle.dp(this@MainActivity, 18)
            setPadding(p, p, p, p)
        }

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Event #${event.id}")
            .setView(textView)
            .setPositiveButton("Copy") { _, _ ->
                copyToClipboard("PortPulse Event", msg)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmClearSession() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Clear Session?")
            .setMessage("Clears the in-memory log buffer and counters. Zero disk writes.")
            .setPositiveButton("Clear") { _, _ ->
                store.clearSession()
                renderAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun handleExternalDisplayChange(display: Display?) {
        if (display == null) {
            if (stressPresentation != null) {
                stopStressTest(logStop = false)
                store.recordEvent(
                    category = EventCategory.STRESS,
                    severity = EventSeverity.DROP,
                    tag = "STRESS",
                    title = "Stress presentation lost external display"
                )
            }
        } else if (autoLaunchStress && stressPresentation == null) {
            launchStressTest(display)
        }
    }

    private fun launchStressTest(target: Display?) {
        val display = target ?: hardwareMonitor.getCurrentExternalDisplay()
        if (display == null) {
            Toast.makeText(this, "No external HDMI/DP display attached", Toast.LENGTH_SHORT).show()
            return
        }
        stopStressTest(logStop = false)
        try {
            val pres = HdmiStressPresentation(this, display, selectedPattern) { fps, frames, stalls, maxGap ->
                uiHandler.post {
                    store.updateStressStats(
                        StressStats(
                            isActive = stressPresentation != null,
                            pattern = selectedPattern,
                            autoLaunchOnConnect = autoLaunchStress,
                            fps = fps,
                            frameCount = frames,
                            frameStalls = stalls,
                            maxFrameGapMs = maxGap
                        )
                    )
                }
            }
            pres.show()
            stressPresentation = pres
            store.updateStressStats(
                StressStats(
                    isActive = true,
                    pattern = selectedPattern,
                    autoLaunchOnConnect = autoLaunchStress
                )
            )
            store.recordEvent(
                category = EventCategory.STRESS,
                severity = EventSeverity.OK,
                tag = "STRESS+",
                title = "Started HDMI stress test (${selectedPattern.label})",
                detail = "Display #${display.displayId}: ${display.name}"
            )
        } catch (t: Throwable) {
            Toast.makeText(this, "Cannot launch Presentation: ${t.message}", Toast.LENGTH_SHORT).show()
            store.recordEvent(
                category = EventCategory.STRESS,
                severity = EventSeverity.WARN,
                tag = "STRESS!",
                title = "Failed to start stress Presentation",
                detail = t.message ?: "unknown error"
            )
        }
    }

    private fun stopStressTest(logStop: Boolean = true) {
        val pres = stressPresentation
        stressPresentation = null
        try {
            pres?.dismiss()
        } catch (_: Throwable) {
        }
        store.updateStressStats(
            store.getStressStats().copy(
                isActive = false,
                pattern = selectedPattern,
                autoLaunchOnConnect = autoLaunchStress
            )
        )
        if (logStop && pres != null) {
            store.recordEvent(
                category = EventCategory.STRESS,
                severity = EventSeverity.INFO,
                tag = "STRESS-",
                title = "Stopped HDMI stress test"
            )
        }
    }

    private fun createToolsCallbacks() = object : DiagnosticsToolsView.Callbacks {
        override fun onRefreshDpAlt() {
            hardwareMonitor.refreshDpAltNow()
            Toast.makeText(this@MainActivity, "Probing Type-C / DP Alt Mode…", Toast.LENGTH_SHORT).show()
        }

        override fun onToggleStressTest() {
            if (stressPresentation != null) stopStressTest() else launchStressTest(null)
        }

        override fun onSelectStressPattern(pattern: StressPattern) {
            selectedPattern = pattern
            stressPresentation?.setPattern(pattern)
            store.updateStressStats(store.getStressStats().copy(pattern = pattern))
            toolsView.render(store)
        }

        override fun onToggleAutoLaunchStress() {
            autoLaunchStress = !autoLaunchStress
            store.updateStressStats(store.getStressStats().copy(autoLaunchOnConnect = autoLaunchStress))
            toolsView.render(store)
        }

        override fun onCopyAdbCommand() {
            copyToClipboard("ADB READ_LOGS command", LogcatMonitor.buildGrantCommand(packageName))
        }

        override fun onCheckLogcatPermission() {
            logcatMonitor.refreshStatus()
            val granted = logcatMonitor.isPermissionGranted()
            Toast.makeText(
                this@MainActivity,
                if (granted) "READ_LOGS is granted!" else "READ_LOGS not granted yet",
                Toast.LENGTH_SHORT
            ).show()
            toolsView.render(store)
        }

        override fun onToggleLogcat() {
            val status = store.getLogcatStatus()
            if (status.isRunning) {
                logcatMonitor.stop()
            } else {
                val ok = logcatMonitor.start()
                if (!ok) {
                    Toast.makeText(this@MainActivity, "Grant READ_LOGS via ADB first", Toast.LENGTH_SHORT).show()
                }
            }
            toolsView.render(store)
        }

        override fun onCopyTxt() {
            val txt = ReportExporter.formatTxt(this@MainActivity, store, currentFilter)
            copyToClipboard("PortPulse Report (TXT)", txt)
        }

        override fun onCopyCsv() {
            val csv = ReportExporter.formatCsv(store, currentFilter)
            copyToClipboard("PortPulse Report (CSV)", csv)
        }

        override fun onShareReport() {
            shareReport()
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Copied ($label)", Toast.LENGTH_SHORT).show()
    }

    private fun shareReport() {
        val payload = ReportExporter.formatForShare(this, store, currentFilter)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "PortPulse USB-C / DP Alt Mode Report")
            putExtra(Intent.EXTRA_TEXT, payload)
        }
        startActivity(Intent.createChooser(intent, "Share Diagnostic Report"))
    }

    private fun applyInsets() {
        rootLayout.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = bars.bottom
                left = bars.left
                right = bars.right
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
            }
            v.setPadding(left, top, right, bottom)
            insets
        }
    }

    private fun startPulseAnimation() {
        pulseAnimator = ObjectAnimator.ofFloat(livePulseDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun triggerHaptic(durationMs: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(durationMs)
                }
            }
        } catch (_: Throwable) {
        }
    }
}
