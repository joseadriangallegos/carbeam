# Android Setup & First-Time Onboarding Guide

This guide walks through installing **CarBeam** on any Android phone (Android 10+ / API 29+), granting the required one-time permissions, and pairing your Tesla, iPad, or desktop browser.

---

## 1. Install the CarBeam APK

1. Download the latest **`carbeam-v*.apk`** from the **[GitHub Releases](../../releases)** page on your Android phone.
2. Tap the downloaded APK to install it. If Android asks, enable **Allow from this source** (*Install unknown apps*).
3. Open **CarBeam** *(if it immediately prompts for screen capture before you finish setup, you can tap Cancel and finish Steps 2–4 first)*.

---

## 2. Configure Your Portal URL

Before pairing, deploy your free Cloudflare Pages portal ([`docs/SELF_HOST_PORTAL.md`](SELF_HOST_PORTAL.md)) to get your `https://<your-project>.pages.dev` URL.

1. In **CarBeam**, tap **⚙ Settings** at the bottom.
2. Under **Local WebRTC connection**, tap **Web portal (tap to edit)**.
3. Paste your Cloudflare Pages URL (e.g. `https://my-carbeam.pages.dev`) and tap **Save**.

---

## 3. Grant One-Time Android Permissions

Stay in **CarBeam → ⚙ Settings** and enable each permission tile at the top:

### A. Touch Control (Accessibility Service) — *Required for touch*
Allows taps, drags, scrolls, and long-presses from the car/tablet browser to control your phone.
1. Tap the **Touch Control** tile in CarBeam Settings (it turns green once active).
2. In Android Accessibility settings, tap **CarBeam** and switch **Use CarBeam** **ON**.

> **Android 13 / 14 / 15+ "Restricted setting" notice:**
> Because CarBeam is sideloaded from GitHub Releases rather than the Play Store, Android initially blocks the Accessibility toggle with *"Restricted setting — For your security, this setting is currently unavailable."*
>
> **How to unlock it (takes 10 seconds):**
> 1. Open **Android Settings → Apps → See all apps → CarBeam**.
> 2. Tap the **⋮** menu in the top-right corner → tap **Allow restricted settings** (confirm with your PIN/fingerprint).
> 3. Return to **CarBeam → ⚙ Settings → Touch Control** and enable **CarBeam** — the toggle will now work normally.

### B. Display Over Other Apps — *Required for rotation & keep-awake*
1. Tap the **Landscape / Allow** tile in CarBeam Settings.
2. Find **CarBeam** and toggle **Allow display over other apps** **ON**.

### C. Battery Optimization (Recommended)
To prevent Android from sleeping the projection service on long drives:
- Go to **Android Settings → Apps → CarBeam → App battery usage → Unrestricted**.

### D. Root Access (Optional — Magisk)
If your phone is rooted with Magisk, tap **Grant** when Magisk prompts for Superuser access. CarBeam automatically enables pure-LAN Tesla mode, 100% system audio (`REMOTE_SUBMIX`), auto-viewport, DPI scaling, split-screen pairs, and OLED dimming (see [`docs/ROOT_MODE.md`](ROOT_MODE.md)).

### E. Audio Permission (Optional)
Only requested if you switch **Audio output** to **Browser** (tap **While using the app**).

> **Dedicated Car Phone Tip:** If you use a dedicated secondary phone in your car (with no payment methods or personal accounts), setting **Android Settings → Security → Screen lock → None** allows CarBeam to wake the screen straight into your cockpit without a lockscreen blocking `MediaProjection`.

---

## 4. Start Projection & Pair Your Browser (One-Time Only)

1. In **CarBeam → ⚙ Settings**, tap the **Projection** tile and tap **Start now** on the Android screen-sharing prompt *(Android 14+ pre-selects Entire Screen automatically)*. The tile will turn green (**Projection active**).
2. Turn on your Android phone's **Wi-Fi Hotspot**.
3. Connect your car or tablet to the Hotspot:
   - **Tesla:** Connect to the Hotspot in Wi-Fi settings and **check "Remain connected in Drive"** so Wi-Fi stays active when you shift into `D`.
   - **iPad / PC:** Connect to the phone's Wi-Fi Hotspot normally.
4. Open your portal URL (`https://my-carbeam.pages.dev`) in the car or tablet browser.
5. On your phone, tap **Pair browser** (or **New code**) in **⚙ Settings** — a **6-character code** appears (valid for 60 seconds).
6. Enter the 6-character code in the browser and tap **Pair**.
   - Pairing is saved locally via a 256-bit device secret—you only need to do this **once per browser**.
   - You can revoke all paired browsers at any time by tapping **Unlink** in Settings.

### Installing as a Fullscreen App (PWA)
- **iPadOS / iOS (Safari):** Tap **Share → Add to Home Screen** to launch CarBeam fullscreen without an address bar.
- **Chrome / Edge (Desktop & Android):** Click the **Install** icon in the address bar (or the **`⬇ Install`** button in CarBeam's bottom dock).

---

## 5. Customizing Your Cockpit

- **★ Favorites & Apps:** Open the **⊞ Apps** tab and tap the **☆** star on your favorite driving apps (Waze, Google Maps, Spotify, etc.) to pin them to **★ Favorites**. Long-press and drag any app icon to reorder.
- **Split-Screen App Pairs (Root):** In **⚙ Settings → Split-screen app pairs**, pick a left app and a right app and tap **+ Add** to create a one-tap double shortcut in **★ Favorites**.
- **Language:** Switch between 9 languages live from the **🌐 Language** bar at the very top of **⚙ Settings** (automatically syncs to the car browser too).

---

## 6. Building from Source & Desktop Testing (Developers)

### Build & Install via ADB
Requires **JDK 17** and **Android SDK 35**.

1. Enable **Developer options** and **USB debugging** on your Android phone and verify with `adb devices`.
2. *(Optional)* Pre-fill your default Portal URL in `android-app/local.properties` (gitignored):
   ```properties
   carbeam.portalUrl=https://my-carbeam.pages.dev
   ```
3. Build, test, and install:
   ```bash
   cd android-app
   ./gradlew testDebugUnitTest assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

### Simulating a Car Screen in Desktop Chrome
1. Open DevTools (`F12`) → **Toggle Device Toolbar** (`Ctrl+Shift+M`).
2. Add a custom viewport matching a Tesla browser area (e.g. `1200 × 860`, DPR `1`).
3. With **Display: Fit to browser** and **Orientation: Auto** enabled (on rooted devices), CarBeam automatically resizes and rotates the phone to match your custom viewport.
