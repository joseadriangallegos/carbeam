# Root Mode Guide (Magisk) — Pure LAN on Tesla, Full-System Audio & Auto-Viewport

CarBeam works without root on stock Android, but rooting a **dedicated secondary car phone** with **Magisk** unlocks four major capabilities automatically (zero extra configuration inside CarBeam):

1. **Pure Local LAN on Tesla (`RootLanHelper`):** Tesla's browser blocks direct connections to RFC1918 Hotspot IPs (`10.x.x.x` / `192.168.x.x`). With root, CarBeam binds `100.64.0.1/32` and `240.3.3.3/32` onto `ap_br_wlan2` with `iptables ACCEPT`, enabling direct **< 15 ms LAN P2P** streaming in the Tesla with zero cellular video traffic.
2. **100% Full-System Browser Audio + Automatic Speaker Mute (`RootAudioHelper`):** Opens Android's native 48 kHz stereo `REMOTE_SUBMIX` as `com.android.shell` (`uid=2000`), capturing all system audio (including apps that opt out of `AudioPlaybackCapture`) while automatically muting the phone's physical speaker.
3. **Edge-to-Edge Browser Aspect Ratio Matching (`RootDisplayHelper`):** Dynamically adapts `wm size` and disables the camera cutout (`noCutout` overlay) to match the exact Tesla/iPad viewport with zero black bars, resetting automatically on disconnect.
4. **Deterministic System-Wide Rotation (`OrientationLockManager`):** Uses `wm user-rotation lock 1 / 0 / free` alongside the overlay so `Auto`, `Landscape`, and `Portrait` never drift out of sync.

---

## Important Precautions

- **Dedicated device recommended:** Unlocking the bootloader performs a **full factory wipe** and may prevent banking apps, Google Wallet, or Play Integrity–protected apps from working.
- Remove any payment methods and use a dedicated Google account on the car phone.
- Follow the official instructions for your exact device model and build number.

---

## High-Level Magisk Setup (Google Pixel Reference)

1. **Unlock the Bootloader:**
   - Enable **Developer options → OEM unlocking** and **USB debugging**.
   - Reboot to bootloader (`adb reboot bootloader`) and run:
     ```bash
     fastboot flashing unlock
     ```
   - Confirm on the device (this wipes all user data).
2. **Extract `init_boot.img` (or `boot.img` on older Pixels):**
   - Download the exact matching **Factory Image** for your device codename and build number from Google's official Pixel Factory Images page.
   - Extract `init_boot.img` (Pixel 7 / 8 / 9 series) from the inner image zip.
3. **Patch with Magisk:**
   - Install the official **Magisk** APK on the phone.
   - Push `init_boot.img` to `/sdcard/Download/`, open **Magisk → Install → Select and Patch a File**, and pull the generated `magisk_patched_*.img` back to your PC.
4. **Flash the Patched Image:**
   ```bash
   adb reboot bootloader
   fastboot flash init_boot magisk_patched.img
   fastboot reboot
   ```
5. **Grant Superuser Access to CarBeam:**
   - Install and open **CarBeam**, start projection once, and tap **Grant** when Magisk prompts for root access.
   - From that point on, CarBeam detects root automatically and enables LAN mode, `REMOTE_SUBMIX` audio, auto-viewport (`wm size`), DPI scaling, split-screen pairs, OLED dimming, and deterministic rotation with zero manual commands.

---

## Recommended Daily Setup: Dedicated Car Phone + Your Primary Phone (iPhone / Android)

The cleanest way to run CarBeam every day—without touching your primary phone's banking apps, Google Wallet, or Apple ecosystem—is to keep a **dedicated rooted secondary Android phone** in the car's center console while keeping your **primary phone** (iPhone or Android) in your pocket.

### How the 3 Wireless Links Work Together

```text
  [ Primary Phone (iPhone / Android) ]
     │                           │
     │ Bluetooth                 │ Personal Hotspot (Internet)
     │ (Calls + Phone Key)       ▼
     │                  [ Dedicated Rooted Android (CarBeam) ]
     │                           │
     │                           │ Wi-Fi Hotspot (Local LAN P2P)
     ▼                           ▼
  [              Tesla / Car Screen (Browser)                ]
```

1. **Car Bluetooth ↔ Primary Phone:** Keep your daily iPhone or Android paired to the car's Bluetooth as usual for hands-free phone calls, messages, and Tesla Phone Key.
2. **Car Wi-Fi ↔ CarBeam Phone's Hotspot:** Connect your Tesla's Wi-Fi to the CarBeam Android phone's Hotspot (*make sure **"Remain connected in Drive"** is checked in the Tesla's Wi-Fi settings!*). All video, touch, and Hi-Fi browser audio travel directly over this local LAN link while the CarBeam phone's speaker stays muted.
3. **Internet for the CarBeam Phone (Waze, Spotify, etc.):**
   - **Option A — Dedicated SIM / eSIM (Simplest):** Put a cheap data-only SIM/eSIM in the CarBeam phone so it always has its own internet.
   - **Option B — Zero Extra SIM (Wi-Fi Sharing / Repeater):** Most modern Pixels and Android phones can stay connected to an upstream Wi-Fi network *while simultaneously* broadcasting their own Hotspot. Connect the CarBeam phone's Wi-Fi to your **primary phone's Personal Hotspot** so apps like Waze and Spotify get internet without a second SIM!

### Pro Tip for iPhone Users: Auto-Wake Personal Hotspot (iOS Shortcuts)

iOS hides its Personal Hotspot SSID after a few minutes of inactivity, so the car phone won't see it until you toggle Hotspot off and on again. You can automate this in 30 seconds with the built-in **Apple Shortcuts** app on your iPhone:

1. Open **Shortcuts → Automation → `+` → Bluetooth**.
2. Choose your car's Bluetooth device (e.g. **Tesla**), select **Is Connected**, and choose **Run Immediately** *(turn off "Notify When Run")*.
3. Add these actions:
   - **Set Personal Hotspot** → **Turn Off**
   - **Wait** → `1 second`
   - **Set Personal Hotspot** → **Turn On**
4. On your CarBeam Android phone, enable **CarBeam → ⚙ Settings → Auto-start on charge** and **Phone brightness while projecting → Dim**, and set **Screen lock → None** *(only on a dedicated car phone with no personal accounts or payment methods)*.

Now getting into the car is completely hands-free: your iPhone connects to Tesla Bluetooth → wakes its Personal Hotspot → the CarBeam phone gets internet and opens CarBeam automatically on the wireless charger → tap your Tesla browser bookmark and drive!
