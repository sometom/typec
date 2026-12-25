# PortPulse

Zero-dependency native Android utility for diagnosing **USB-C**, **DisplayPort Alt Mode (DP Alt)**, and **HDMI connection drops** — built specifically with the Samsung Galaxy S22 in mind.

- **Pure Android SDK** (no Compose, no AndroidX, no third-party libraries)
- **Strict Zero Disk Writes** (no databases, no `SharedPreferences`, no cache/temp files; all telemetry and up to 5,000 log events stay in RAM)
- **Live Hardware Monitors**: `DisplayManager`, `UsbManager`, `BatteryManager`, `USB_STATE`, read-only `sysfs` DP Alt Mode probe (`typec` / `drm` / `extcon` / USB Billboard `0x11` detection)
- **HDMI Presentation Stress Test**: Color bars, checkerboard, sync bar (FPS & frame stalls), and power-pulse brownout test
- **Optional ADB `READ_LOGS` Stream**: Captures Samsung `secdp`, `ccic`, `pdic`, `extcon`, `usbc`, `DisplayManagerService`, and DeX drops right inside the app

---

## Using ADB from Linux

You do **not** need ADB for normal PortPulse monitoring (`DisplayManager`, `USB`, voltage/current sparkline, and HDMI stress testing work out of the box).  
Granting `READ_LOGS` via ADB unlocks real-time Samsung kernel/driver logs (`secdp`, `ccic`, `pdic`, `extcon`) inside PortPulse so you can see *why* your Galaxy S22 drops HDMI immediately after connecting.

### 1. Install `adb` on Linux

- **Debian / Ubuntu / Mint**:
  ```bash
  sudo apt update && sudo apt install -y android-tools-adb
  ```
- **Fedora**:
  ```bash
  sudo dnf install -y android-tools
  ```
- **Arch / Manjaro**:
  ```bash
  sudo pacman -S --needed android-tools
  ```

Verify it works:
```bash
adb version
```

If USB shows `no permissions` on Linux, add udev rules (Samsung vendor ID `04e8`):
```bash
echo 'SUBSYSTEM=="usb", ATTR{idVendor}=="04e8", MODE="0666", GROUP="plugdev"' | sudo tee /etc/udev/rules.d/51-samsung-adb.rules
sudo udevadm control --reload-rules && sudo udevadm trigger
adb kill-server && adb start-server
```

---

### 2. Enable Developer Options & USB / Wireless Debugging on Galaxy S22

1. Open **Settings → About phone → Software information**.
2. Tap **Build number** 7 times until Developer mode is enabled.
3. Go back to **Settings → Developer options**.
4. Enable **USB debugging** (for one-time permission grant over USB), **OR** enable **Wireless debugging** if you want to keep the S22's USB-C port **completely free** while plugging in your HDMI cable.

#### Option A: Connect via USB
Plug the S22 into your Linux PC, approve the RSA prompt on the phone, and verify:
```bash
adb devices
```
You should see `<serial>    device`.

#### Option B: Connect via Wireless ADB (Recommended for HDMI / DeX testing)
Because the Galaxy S22 only has one USB-C port, **Wireless ADB** lets you keep the port completely free so you can plug/unplug your HDMI cable while watching live `logcat` on Linux.

**Prerequisites**
- Both your Linux PC and Galaxy S22 must be on the **same Wi-Fi network** (disable VPNs or router AP/client isolation).
- Make sure `adb` is version 30+ (`adb version`).

##### Method 1: Native Wireless Debugging (Android 11+ / no cable required)
1. On your S22, open **Settings → Developer options → Wireless debugging** and toggle it **ON** (tap *Allow* on your trusted Wi-Fi prompt).
2. Tap **Pair device with pairing code** to display an **IP address**, **pairing port**, and **6-digit code**.
   *(Keep this popup open while running `adb pair` — the pairing port closes if you dismiss it.)*
3. On Linux, pair once:
   ```bash
   adb pair <PHONE_IP>:<PAIR_PORT>
   # Enter the 6-digit pairing code when prompted
   ```
4. Dismiss the popup and read the **main IP address & connect port** shown under *IP address & Port* (note: this port is **different** from the pairing port and changes each time you toggle Wireless debugging).
5. Connect from Linux:
   ```bash
   adb connect <PHONE_IP>:<CONNECT_PORT>
   adb devices
   ```
   You should see `<PHONE_IP>:<CONNECT_PORT>    device`.

*(Optional — check mDNS auto-discovery if `avahi` / `adb` mDNS is available:)*
```bash
adb mdns services
```

##### Method 2: Legacy `adb tcpip 5555` Fallback (USB bootstrap)
If Wireless debugging pairing fails on your network, you can switch an existing USB connection over to Wi-Fi:
1. Plug the S22 into Linux via USB and confirm `adb devices` shows `device`.
2. Switch ADB daemon to TCP port `5555`:
   ```bash
   adb tcpip 5555
   ```
3. Unplug the USB cable (your S22 USB-C port is now free for HDMI!).
4. Find the S22's Wi-Fi IP (**Settings → Connections → Wi-Fi → gear icon → View more → IP address**) and connect:
   ```bash
   adb connect <PHONE_IP>:5555
   adb devices
   ```
   *(This resets back to USB-only after a phone reboot.)*

##### Disconnecting & Security
When you're finished troubleshooting, disconnect and toggle **Wireless debugging** OFF on the phone:
```bash
adb disconnect
```

##### Wireless ADB Troubleshooting (Linux)
| Error / Symptom | Cause | Fix |
| :--- | :--- | :--- |
| **`failed to connect: Connection refused`** | Used the pairing port instead of the main connect port, or Wireless debugging was toggled off | Re-read the main *IP address & Port* on the Wireless debugging screen |
| **`failed to authenticate` / pairing fails** | Popup closed early or wrong 6-digit code | Re-open **Pair device with pairing code** and retry immediately |
| **`No route to host` / timeout** | Different VLAN/guest Wi-Fi, AP isolation, or active VPN | Put both devices on the same SSID, disable VPNs/client isolation |
| **`device offline`** | Stale wireless transport after Wi-Fi sleep/switch | Run `adb kill-server && adb start-server`, then `adb connect <PHONE_IP>:<CONNECT_PORT>` |
| **UFW / firewall blocking** | Linux firewall blocks outgoing/mDNS responses | Check `sudo ufw status` (ensure LAN traffic and UDP `5353` for mDNS aren't blocked) |

---

### 3. Grant `READ_LOGS` to PortPulse

Run this once (persists across app restarts until you uninstall or revoke it):

```bash
adb shell pm grant com.aistudio.portpulse.k7x2qm android.permission.READ_LOGS
```

Then inside PortPulse:
1. Open the **DP Alt & Tools** tab.
2. Scroll to **Optional ADB Kernel Logcat**.
3. Tap **Recheck** (badge switches to **GRANTED**).
4. Tap **Start Logcat** and switch back to **Live & History**.
5. Plug in your USB-C-to-HDMI cable — all matching `secdp`, `ccic`, `pdic`, `extcon`, `usbc`, and `DisplayManagerService` lines appear live in the scrollable history and trigger automatic root-cause hints.

> **Tip**: Because PortPulse performs **zero disk writes**, the permission itself is stored by Android OS (not by PortPulse), and `logcat` is read strictly as a read-only stdout stream in RAM.

To **revoke** the permission when you are done troubleshooting:
```bash
adb shell pm revoke com.aistudio.portpulse.k7x2qm android.permission.READ_LOGS
```

---

### 4. Bonus: Live Filtered `logcat` Directly in Linux Terminal

If you want to watch Samsung S22 DP Alt Mode and DeX drops side-by-side on your Linux monitor via Wireless Debugging while the HDMI cable disconnects:

```bash
adb logcat -v threadtime -T 1 | grep -iE 'secdp|ccic|pdic|extcon|usbc|dwc3|dp_alt|displayport|hpd|edid|hdcp|billboard|DisplayManagerService|DesktopMode|SemDesktopMode|\[DMS\]|SamsungDex'
```

Or using tag filtering directly:
```bash
adb logcat -s secdp ccic pdic extcon usbc DesktopModeService SemDesktopMode DisplayManagerService Hdcp DisplayHdcp WindowManager:I *:S
```

To clear old buffer noise right before plugging in the cable:
```bash
adb logcat -c
```

---

### 5. What to Look For (Galaxy S22 Instant Disconnect & DeX Clues)

| Symptom in Logs / PortPulse | Likely Cause | What to Test Next |
| :--- | :--- | :--- |
| **`pdic` / `hard reset` / `VDM fail`** | USB-PD power contract reset or unpowered adapter brownout | Plug external PD charger into hub/adapter or try a different adapter |
| **`secdp` + `link training fail` / `AUX` error** | Signal attenuation on 10 Gbps cable/extension or non-DP cable | Test direct USB-C-to-HDMI cable without inline 10 Gbps coupler/extension |
| **`USB Billboard (0x11)` detected** | Adapter explicitly fell back from DP Alt Mode negotiation | Confirm both cable & adapter are rated for DP Alt Mode (USB 3.2 Gen 2 / 10 Gbps alone doesn't guarantee reliable passive video over long runs) |
| **`HDCP authentication failed` / `protected buffer`** | HDCP 2.2/1.4 handshake failure causing DeX/HDMI drop loop | Test direct cable without splitters/capture cards; check monitor HDCP version |
| **`DesktopModeService` low battery / thermal** | DeX blocked or killed by low power or overheat guard | Charge S22 / power hub via PD and let phone cool before retrying |
| **`ccic` detach / `HPD low` / `moisture`** | Physical pin bounce, loose port lint, or Samsung liquid sensor | Flip USB-C connector 180°, inspect/clean port gently, test gently holding steady |
| **Voltage dip ≥ 160 mV on attach** | Power brownout when external HDMI transceiver initializes | Power the adapter/monitor separately |
| **Rapid Flap (< 3s) in `DROPS` filter** | Handshake/EDID loop between S22 and monitor | Try a lower monitor resolution/refresh rate (1080p@60Hz) or disable HDR/FreeSync |

---

## GitHub Actions APK Releases

The workflow at `.github/workflows/release-apk.yml` runs on **every push** using:
- `actions/checkout@v7`
- `actions/setup-java@v6` (Temurin JDK 21)
- `gradle/actions/setup-gradle@v6`
- `softprops/action-gh-release@v3`

### Signing Behavior
- **With secrets configured**: Add `KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` (matching key alias `upload`) under **Settings → Secrets and variables → Actions**. The workflow decodes the keystore and builds a production-signed release APK.
- **Without secrets (default fallback)**: The workflow automatically generates a temporary signing keystore with alias `upload` so every push still outputs a signed, installable release APK plus its `.sha256` checksum on the GitHub Releases page.
