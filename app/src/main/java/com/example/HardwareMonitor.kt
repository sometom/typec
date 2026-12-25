package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import java.util.Locale

/**
 * Coordinates DisplayManager, UsbManager, BatteryManager, USB_STATE broadcasts,
 * and read-only DP Alt Mode / power polling. Zero disk writes.
 */
class HardwareMonitor(
    private val context: Context,
    private val store: DiagnosticStore,
    private val onExternalDisplayChanged: (Display?) -> Unit
) {

    companion object {
        private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
        private const val ACTION_ENTER_DEX = "android.app.action.ENTER_KNOX_DESKTOP_MODE"
        private const val ACTION_EXIT_DEX = "android.app.action.EXIT_KNOX_DESKTOP_MODE"
        private const val ACTION_SEM_DEX_UPDATE = "com.samsung.android.intent.action.SEM_DESKTOP_MODE_UPDATE"
        private const val POLL_INTERVAL_MS = 1000L
        private const val PROBE_EVERY_N_TICKS = 2
    }

    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val dpAltProbe = DpAltProbe(context)
    private val handler = Handler(Looper.getMainLooper())

    private var started = false
    private var tickCount = 0
    private var lastPlugType = ""
    private var lastUsbConnected: Boolean? = null
    private var lastUsbConfigured: Boolean? = null
    private var knownExternalIds = HashSet<Int>()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) return
            val display = displayManager.getDisplay(displayId) ?: return
            knownExternalIds.add(displayId)
            val snap = toSnapshot(display)
            store.onDisplayConnected(snap)
            refreshDpAltAsync()
            onExternalDisplayChanged(display)
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) return
            val display = displayManager.getDisplay(displayId) ?: return
            if (!knownExternalIds.contains(displayId)) {
                knownExternalIds.add(displayId)
                store.onDisplayConnected(toSnapshot(display))
                onExternalDisplayChanged(display)
            } else {
                store.onDisplayChanged(toSnapshot(display))
            }
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) return
            knownExternalIds.remove(displayId)
            store.onDisplayDisconnected(displayId)
            refreshDpAltAsync()
            val remaining = getCurrentExternalDisplay()
            onExternalDisplayChanged(remaining)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryIntent(intent, logTransition = true)
                Intent.ACTION_POWER_CONNECTED -> store.recordEvent(
                    category = EventCategory.POWER,
                    severity = EventSeverity.OK,
                    tag = "PWR+",
                    title = "External power source connected"
                )
                Intent.ACTION_POWER_DISCONNECTED -> store.recordEvent(
                    category = EventCategory.POWER,
                    severity = EventSeverity.WARN,
                    tag = "PWR-",
                    title = "External power source disconnected"
                )
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = extractUsbDevice(intent)
                    val desc = formatUsbDevice(device)
                    store.recordUsbTransition(
                        attached = true,
                        tag = "USB+",
                        title = "USB host device attached",
                        detail = desc,
                        raw = device?.toString() ?: ""
                    )
                    refreshDpAltAsync()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = extractUsbDevice(intent)
                    val desc = formatUsbDevice(device)
                    store.recordUsbTransition(
                        attached = false,
                        tag = "USB-",
                        title = "USB host device detached",
                        detail = desc,
                        raw = device?.toString() ?: ""
                    )
                    refreshDpAltAsync()
                }
                ACTION_USB_STATE -> handleUsbStateIntent(intent)
                ACTION_ENTER_DEX -> {
                    store.updateDexState("Active", reason = "Entered DeX broadcast")
                    store.recordEvent(
                        category = EventCategory.DEX,
                        severity = EventSeverity.OK,
                        tag = "DEX+",
                        title = "Samsung DeX entered",
                        detail = "Broadcast: ENTER_KNOX_DESKTOP_MODE"
                    )
                }
                ACTION_EXIT_DEX -> {
                    store.updateDexState("Inactive", reason = "Exited DeX broadcast")
                    store.recordEvent(
                        category = EventCategory.DEX,
                        severity = EventSeverity.WARN,
                        tag = "DEX-",
                        title = "Samsung DeX exited",
                        detail = "Broadcast: EXIT_KNOX_DESKTOP_MODE"
                    )
                }
                ACTION_SEM_DEX_UPDATE -> {
                    val extrasStr = try {
                        intent.extras?.keySet()?.joinToString(", ") { k ->
                            "$k=${intent.extras?.get(k)}"
                        } ?: "no extras"
                    } catch (_: Throwable) {
                        "extras unreadable"
                    }
                    val lower = extrasStr.lowercase(Locale.US)
                    val failed = lower.contains("fail") || lower.contains("error") || lower.contains("disconnect")
                    val enabled = lower.contains("true") || lower.contains("enabled") || lower.contains("enter")
                    store.updateDexState(
                        state = when {
                            failed -> "Failed / Dropped"
                            enabled -> "Active"
                            else -> "Updated"
                        },
                        isFailure = failed,
                        reason = extrasStr.take(64)
                    )
                    store.recordEvent(
                        category = EventCategory.DEX,
                        severity = if (failed) EventSeverity.DROP else EventSeverity.INFO,
                        tag = if (failed) "DEX!" else "DEX",
                        title = if (failed) "Samsung DeX failure / drop update" else "Samsung DeX state updated",
                        detail = extrasStr,
                        rawPayload = "action=$ACTION_SEM_DEX_UPDATE, $extrasStr"
                    )
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!started) return
            sampleBatteryQuick()
            tickCount++
            if (tickCount % PROBE_EVERY_N_TICKS == 0) {
                refreshDpAltAsync()
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    fun start() {
        if (started) return
        started = true

        logDeviceFingerprint()
        displayManager.registerDisplayListener(displayListener, handler)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_STATE)
            addAction(ACTION_ENTER_DEX)
            addAction(ACTION_EXIT_DEX)
            addAction(ACTION_SEM_DEX_UPDATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(systemReceiver, filter)
        }

        // Scan any already-attached external displays
        val externalDisplays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val existing = if (externalDisplays.isNotEmpty()) {
            externalDisplays.first()
        } else {
            displayManager.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
        }
        if (existing != null) {
            knownExternalIds.add(existing.displayId)
            store.onDisplayConnected(toSnapshot(existing))
            onExternalDisplayChanged(existing)
        } else {
            onExternalDisplayChanged(null)
        }

        checkDexConfiguration(logIfActive = true)
        refreshDpAltAsync()
        handler.post(pollRunnable)
    }

    fun stop() {
        if (!started) return
        started = false
        handler.removeCallbacks(pollRunnable)
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
        try {
            context.unregisterReceiver(systemReceiver)
        } catch (_: Throwable) {
        }
    }

    fun getCurrentExternalDisplay(): Display? {
        val presentationDisplays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        if (presentationDisplays.isNotEmpty()) return presentationDisplays.first()
        return displayManager.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    }

    fun refreshDpAltNow() {
        checkDexConfiguration(logIfActive = false)
        refreshDpAltAsync()
    }

    private fun checkDexConfiguration(logIfActive: Boolean) {
        try {
            val config = context.resources.configuration
            val isDeskUi = (config.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
                android.content.res.Configuration.UI_MODE_TYPE_DESK
            val semEnabled = try {
                val field = config.javaClass.getField("semDesktopModeEnabled")
                field.getInt(config) == 1
            } catch (_: Throwable) {
                false
            }
            if (isDeskUi || semEnabled) {
                store.updateDexState("Active", reason = if (semEnabled) "semDesktopModeEnabled=1" else "UI_MODE_TYPE_DESK")
                if (logIfActive) {
                    store.recordEvent(
                        category = EventCategory.DEX,
                        severity = EventSeverity.OK,
                        tag = "DEX",
                        title = "Samsung DeX already active",
                        detail = "deskUi=$isDeskUi • semDesktopMode=$semEnabled"
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun refreshDpAltAsync() {
        Thread({
            val snap = dpAltProbe.probe()
            store.updateDpAltSnapshot(snap)
        }, "PortPulse-DpProbe").apply {
            isDaemon = true
            start()
        }
    }

    private fun sampleBatteryQuick() {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            handleBatteryIntent(sticky, logTransition = false)
        }
    }

    private fun handleBatteryIntent(intent: Intent, logTransition: Boolean) {
        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else 0
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val plugLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Battery"
        }

        val currentMa = readNormalizedCurrentMa()

        val sample = PowerSample(
            timestampMs = System.currentTimeMillis(),
            voltageMv = voltageMv,
            currentMa = currentMa,
            tempTenthsC = tempTenths,
            levelPct = pct,
            plugType = plugLabel,
            isCharging = isCharging
        )
        store.recordPowerSample(sample)

        if (logTransition && lastPlugType.isNotEmpty() && lastPlugType != plugLabel) {
            store.recordEvent(
                category = EventCategory.POWER,
                severity = if (plugLabel == "Battery") EventSeverity.WARN else EventSeverity.OK,
                tag = "PLUG",
                title = "Power source: $lastPlugType → $plugLabel",
                detail = "${voltageMv}mV • ${currentMa}mA • ${String.format(Locale.US, "%.1f", tempTenths / 10f)}°C"
            )
        }
        lastPlugType = plugLabel
    }

    /**
     * Samsung devices occasionally report BATTERY_PROPERTY_CURRENT_NOW in mA instead of µA.
     * Normalize values with abs > 15000 from µA to mA.
     */
    private fun readNormalizedCurrentMa(): Int {
        val raw = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        if (raw == Int.MIN_VALUE || raw == 0) return 0
        return if (kotlin.math.abs(raw) > 15_000) raw / 1000 else raw
    }

    private fun handleUsbStateIntent(intent: Intent) {
        val connected = intent.getBooleanExtra("connected", false)
        val configured = intent.getBooleanExtra("configured", false)
        val mtp = intent.getBooleanExtra("mtp", false)
        val adb = intent.getBooleanExtra("adb", false)
        val hostConnected = intent.getBooleanExtra("host_connected", false)

        if (lastUsbConnected == connected && lastUsbConfigured == configured) return
        lastUsbConnected = connected
        lastUsbConfigured = configured

        val flags = ArrayList<String>()
        if (configured) flags.add("configured")
        if (hostConnected) flags.add("host")
        if (mtp) flags.add("mtp")
        if (adb) flags.add("adb")
        val flagStr = if (flags.isEmpty()) "none" else flags.joinToString(",")

        store.recordUsbTransition(
            attached = connected,
            tag = "USTAT",
            title = if (connected) "USB state: connected" else "USB state: disconnected",
            detail = "flags=$flagStr",
            raw = "connected=$connected, configured=$configured, host=$hostConnected, mtp=$mtp, adb=$adb"
        )
        refreshDpAltAsync()
    }

    private fun toSnapshot(display: Display): DisplaySnapshot {
        val mode = display.mode
        val stateName = when (display.state) {
            Display.STATE_ON -> "ON"
            Display.STATE_OFF -> "OFF"
            Display.STATE_DOZE -> "DOZE"
            Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND"
            Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
            else -> "STATE_${display.state}"
        }
        return DisplaySnapshot(
            displayId = display.displayId,
            name = display.name ?: "External Display",
            width = mode.physicalWidth,
            height = mode.physicalHeight,
            refreshHz = mode.refreshRate,
            state = stateName,
            modeCount = display.supportedModes.size,
            isExternal = display.displayId != Display.DEFAULT_DISPLAY
        )
    }

    private fun logDeviceFingerprint() {
        val kernel = System.getProperty("os.version") ?: "unknown"
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val builtInInfo = if (defaultDisp != null) {
            val m = defaultDisp.mode
            "${m.physicalWidth}x${m.physicalHeight}@${String.format(Locale.US, "%.0f", m.refreshRate)}Hz"
        } else "unknown"

        store.recordEvent(
            category = EventCategory.SYSTEM,
            severity = EventSeverity.INFO,
            tag = "INIT",
            title = "PortPulse ready — in-memory only (0 disk writes)",
            detail = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • $builtInInfo",
            rawPayload = "device=${Build.DEVICE}, board=${Build.BOARD}, hardware=${Build.HARDWARE}, abi=$abi, kernel=$kernel, pkg=${context.packageName}"
        )
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    private fun formatUsbDevice(device: UsbDevice?): String {
        if (device == null) return "Unknown USB device"
        val vid = "%04x".format(device.vendorId)
        val pid = "%04x".format(device.productId)
        val name = device.productName ?: "USB Device"
        val cls = "0x%02x".format(device.deviceClass)
        val billboardNote = if (device.deviceClass == 0x11) " [BILLBOARD - DP FAILED]" else ""
        return "$name (VID=$vid PID=$pid class=$cls)$billboardNote"
    }
}
