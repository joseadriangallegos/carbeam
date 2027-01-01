# Android Setup & Testing Guide

This guide walks through installing, configuring, and testing **CarBeam** on an Android phone (Android 10+ / API 29+) using a PC, iPad, or car browser.

---

## 1. Connect via ADB (USB or Wireless)

1. On your Android device, enable **Settings → About phone → Tap "Build number" 7 times** to unlock Developer Options.
2. Open **Settings → System → Developer options** and enable **USB debugging** (or **Wireless debugging**).
3. Verify the device is visible:
   ```bash
   adb devices
   ```

---

## 2. Configure Your Portal URL & Build the APK

CarBeam connects to your own Cloudflare Pages signaling portal (`functions/api/signal.js`).

1. Create or edit `android-app/local.properties` (this file is gitignored):
   ```properties
   carbeam.portalUrl=https://your-carbeam-portal.pages.dev
   ```
2. Build and install the debug APK:
   ```bash
   cd android-app
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

---

## 3. First-Time Permissions on the Phone

Open **CarBeam** on your Android phone and grant the following permissions in **⚙ Settings**:

1. **Touch Control (Accessibility Service):** Required so taps, drags, and scrolls in the browser control the phone.
   - Tap **Touch Control** in CarBeam Settings → enable **CarBeam** in Android Accessibility settings.
2. **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`):** Required for orientation control and keeping the screen awake across all apps while projecting.
3. **Screen Capture (`MediaProjection`):** Tap **Start Projection** and accept the Android screen sharing prompt (Android 14+ pre-selects *Entire Screen* automatically).
4. **Audio (Optional):** Only requested if you switch **Audio Output** to **Browser**.

> **Dedicated Car Phone Tip:** If you use a dedicated secondary phone in your car (with no payment methods or personal accounts), setting **Settings → Security → Screen lock → None** allows CarBeam to wake the screen straight into your cockpit without a lockscreen blocking `MediaProjection`.

---

## 4. Pair & Connect from a Browser (iPad, PC, or Tesla)

1. Turn on your Android phone's **Wi-Fi Hotspot** and connect your tablet, PC, or car to it.
2. Open your deployed portal URL (`https://your-carbeam-portal.pages.dev`) in Safari, Chrome, Edge, or the Tesla browser.
3. On the phone, open **CarBeam → ⚙ Settings → Pair Browser** to generate a 60-second, 6-character code.
4. Enter the code in the browser—pairing is persisted locally via a 256-bit device secret so you only need to pair once per browser.

### Installing as a Fullscreen App (PWA)
- **iPadOS / iOS (Safari):** Tap **Share → Add to Home Screen** to launch CarBeam fullscreen without an address bar.
- **Chrome / Edge (Desktop & Android):** Click the **Install** icon in the address bar (or the **`⬇ Install`** button in CarBeam's bottom dock).

---

## 5. Simulating a Car Screen on Desktop Chrome

1. Open DevTools (`F12`) → **Toggle Device Toolbar** (`Ctrl+Shift+M`).
2. Add a custom viewport matching a Tesla browser area (e.g. `1200 × 860`, DPR `1`).
3. With **Screen: Match Browser** and **Orientation: Auto** enabled (on rooted devices), CarBeam automatically resizes and rotates the phone to match your custom viewport.
