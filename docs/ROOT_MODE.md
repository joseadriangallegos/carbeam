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
   - From that point on, CarBeam detects root automatically and enables LAN mode, `REMOTE_SUBMIX` audio, auto-viewport (`wm size`), and deterministic rotation with zero manual commands.
