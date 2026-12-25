package com.example

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.File

/**
 * Strictly read-only probe of Linux Type-C, DP Alt Mode, DRM, extcon sysfs nodes
 * and Android UsbManager devices. Gracefully reports SELinux restrictions on stock ROMs.
 */
class DpAltProbe(context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    fun probe(): DpAltSnapshot {
        var readableCount = 0
        var restrictedCount = 0

        fun readNode(path: String): String? {
            return try {
                val f = File(path)
                if (!f.exists()) return null
                val text = f.readText().trim()
                if (text.isNotEmpty()) {
                    readableCount++
                    text
                } else null
            } catch (_: SecurityException) {
                restrictedCount++
                null
            } catch (_: Throwable) {
                restrictedCount++
                null
            }
        }

        val portBase = "/sys/class/typec/port0"
        val dataRole = extractActiveToken(readNode("$portBase/data_role")) ?: "Restricted"
        val powerRole = extractActiveToken(readNode("$portBase/power_role")) ?: "Restricted"
        val orientation = readNode("$portBase/orientation") ?: "Restricted"
        val powerMode = readNode("$portBase/power_operation_mode") ?: "Restricted"
        val vconnSource = readNode("$portBase/vconn_source") ?: "Restricted"

        // Check partner alternate modes for VESA DisplayPort SVID 0xff01
        val svids = ArrayList<String>()
        var dpModeActive = false
        try {
            val partnerDir = File("/sys/class/typec/port0-partner")
            if (partnerDir.exists()) {
                val children = partnerDir.listFiles()
                if (children != null) {
                    readableCount++
                    for (child in children) {
                        if (child.isDirectory && child.name.startsWith("port0-partner")) {
                            val svid = readNode("${child.absolutePath}/svid")
                            val active = readNode("${child.absolutePath}/active")
                            val mode = readNode("${child.absolutePath}/mode")
                            if (svid != null) {
                                val normalized = svid.lowercase()
                                svids.add("0x${normalized.removePrefix("0x")}(m=${mode ?: "?"},act=${active ?: "?"})")
                                if (normalized.contains("ff01") && (active == "yes" || active == "1")) {
                                    dpModeActive = true
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            restrictedCount++
        } catch (_: Throwable) {
            restrictedCount++
        }

        // Check DRM DisplayPort / HDMI connector state
        var drmConnector = "Unavailable"
        var drmStatus = "Unavailable"
        var drmModes = "—"
        try {
            val drmDir = File("/sys/class/drm")
            val entries = drmDir.listFiles()
            if (entries != null) {
                readableCount++
                val dpEntry = entries.firstOrNull {
                    it.name.contains("DP", ignoreCase = true) ||
                        it.name.contains("HDMI", ignoreCase = true)
                }
                if (dpEntry != null) {
                    drmConnector = dpEntry.name
                    drmStatus = readNode("${dpEntry.absolutePath}/status") ?: "Restricted"
                    val modesText = readNode("${dpEntry.absolutePath}/modes")
                    drmModes = modesText?.lineSequence()?.take(3)?.joinToString(", ") ?: "—"
                    if (drmStatus.equals("connected", ignoreCase = true)) {
                        dpModeActive = true
                    }
                }
            }
        } catch (_: Throwable) {
            restrictedCount++
        }

        // Check extcon switches (DP / HDMI / USB)
        val extconItems = ArrayList<String>()
        try {
            val extconDir = File("/sys/class/extcon")
            val entries = extconDir.listFiles()
            if (entries != null) {
                readableCount++
                for (entry in entries) {
                    val state = readNode("${entry.absolutePath}/state") ?: continue
                    if (state.contains("DP", ignoreCase = true) ||
                        state.contains("HDMI", ignoreCase = true) ||
                        state.contains("USB", ignoreCase = true)
                    ) {
                        val compact = state.replace('\n', ' ').trim()
                        extconItems.add("${entry.name}: $compact")
                        if (compact.contains("DP=1") || compact.contains("HDMI=1")) {
                            dpModeActive = true
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            restrictedCount++
        }

        // Always inspect UsbManager devices (works unrooted with zero permissions!)
        val (usbSummary, billboard) = inspectUsbDevices()

        val access = when {
            readableCount > 0 && restrictedCount == 0 -> ProbeAccess.LIVE
            readableCount > 0 -> ProbeAccess.PARTIAL
            else -> ProbeAccess.SELINUX_RESTRICTED
        }

        val note = when (access) {
            ProbeAccess.LIVE -> "Kernel Type-C/DRM sysfs nodes are readable."
            ProbeAccess.PARTIAL -> "Partial sysfs access. Grant ADB READ_LOGS for full secdp/ccic/pdic traces."
            ProbeAccess.SELINUX_RESTRICTED ->
                "Stock Android SELinux hides /sys/class/typec & drm from apps. Grant ADB READ_LOGS for real S22 secdp/ccic/pdic events."
        }

        val portState = when {
            dpModeActive -> "DP Alt Active"
            billboard -> "Billboard Fallback"
            dataRole != "Restricted" -> "$dataRole / $powerRole"
            else -> "Sysfs Locked"
        }

        return DpAltSnapshot(
            portState = portState,
            dataRole = dataRole,
            powerRole = powerRole,
            orientation = orientation,
            powerMode = powerMode,
            vconnSource = vconnSource,
            altModeSvids = if (svids.isEmpty()) "None visible" else svids.joinToString(", "),
            dpModeActive = dpModeActive,
            drmConnector = drmConnector,
            drmStatus = drmStatus,
            drmModes = drmModes,
            extconSummary = if (extconItems.isEmpty()) "Restricted / none" else extconItems.take(2).joinToString(" | "),
            usbDevicesSummary = usbSummary,
            billboardDetected = billboard,
            probeAccess = access,
            note = note,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun inspectUsbDevices(): Pair<String, Boolean> {
        val map = try {
            usbManager?.deviceList ?: emptyMap()
        } catch (_: Throwable) {
            return Pair("UsbManager unavailable", false)
        }
        if (map.isEmpty()) return Pair("No USB host devices", false)

        var billboard = false
        val labels = ArrayList<String>()
        for ((_, dev) in map) {
            if (isBillboardDevice(dev)) billboard = true
            val vid = "%04x".format(dev.vendorId)
            val pid = "%04x".format(dev.productId)
            val product = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                dev.productName ?: "USB Device"
            } else {
                "USB Device"
            }
            val tag = if (isBillboardDevice(dev)) " [BILLBOARD]" else ""
            labels.add("$product ($vid:$pid)$tag")
        }
        return Pair(labels.joinToString("; "), billboard)
    }

    private fun isBillboardDevice(device: UsbDevice): Boolean {
        // USB Billboard Device Class is 0x11 (17) — indicates failed Alternate Mode entry
        if (device.deviceClass == 0x11) return true
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == 0x11 || iface.interfaceClass == UsbConstants.USB_CLASS_MISC && iface.interfaceSubclass == 0x00 && device.deviceClass == 0x11) {
                return true
            }
        }
        return false
    }

    private fun extractActiveToken(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val start = raw.indexOf('[')
        val end = raw.indexOf(']')
        return if (start >= 0 && end > start) raw.substring(start + 1, end) else raw
    }
}
