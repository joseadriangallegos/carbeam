<p align="center">
  <img src="web-client/icons/icon-512.png" alt="CarBeam Logo" width="120" height="120" />
</p>

<h1 align="center">CarBeam</h1>

<p align="center">
  <strong>Free, open-source, zero-hardware Android screen projection &amp; touch control for Tesla &amp; car browsers over local WebRTC P2P.</strong>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="MIT License" /></a>
  <a href="android-app/"><img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84?logo=android&logoColor=white" alt="Android 10+" /></a>
  <a href="web-client/"><img src="https://img.shields.io/badge/Transport-WebRTC%20P2P-0EA5E9" alt="WebRTC P2P" /></a>
  <a href="web-client/manifest.webmanifest"><img src="https://img.shields.io/badge/Web%20Client-Installable%20PWA-2563EB" alt="Installable PWA" /></a>
</p>

CarBeam turns any Android phone into a wireless car-cockpit host that streams directly to your **Tesla browser** (Park &amp; Drive), **iPad**, or any modern Chromium/Safari browser—with **no dongles**, **no paid subscriptions**, and **no proprietary protocol keys**.

<p align="center">
  <img src="docs/screenshots/demo.gif" alt="CarBeam 15-Second Demo in 16-Inch Tesla Viewport" width="88%" />
</p>

## Screenshots

<p align="center">
  <img src="docs/screenshots/waze-16inch.png" alt="CarBeam — Dark-Mode Waze on 16-Inch Tesla Screen" width="49%" />
  <img src="docs/screenshots/split-screen-waze-ytm.png" alt="CarBeam — Split-Screen Waze + YouTube Music" width="49%" />
</p>
<p align="center">
  <img src="docs/screenshots/maps-16inch.png" alt="CarBeam — Google Maps Fullscreen 16-Inch Cockpit" width="49%" />
  <img src="docs/screenshots/apps-grid.png" alt="CarBeam — Apps Launcher Grid" width="49%" />
</p>
<p align="center">
  <img src="docs/screenshots/settings.png" alt="CarBeam — Settings &amp; 9-Language Selector" width="68%" />
</p>

---

## Highlights

- **Low-Latency WebRTC P2P Video &amp; Touch *(100% Local LAN on rooted smartphones &amp; tablets)*:** Hardware-accelerated H.264 streaming via `MediaProjection` + `VirtualDisplay`, rendered directly onto `<canvas>` via `MediaStreamTrackProcessor` on Chromium/Tesla for uninterrupted **Drive-mode** operation (verified over 50+ km with Waze + music), with LAN-first negotiation (10 s) and optional self-hosted TURNS `:443` fallback for non-rooted Tesla setups.
- **Bidirectional Touch Control:** Full tap, drag, scroll, and long-press injection via Android `AccessibilityService` (`dispatchGesture`).
- **Hi-Fi System Audio to Browser (`AudioWorklet`):**
  - Optional **Phone | Browser** audio routing synced two-way with the web dock (`🔊 / 🔇`).
  - **3 live-switchable quality levels:** `1 · Low` (24 kHz mono IMA-ADPCM, ~96 kbps), `2 · Medium` (48 kHz mono IMA-ADPCM, ~192 kbps), and `3 · Maximum` (48 kHz stereo 16-bit lossless PCM, ~1.5 Mbps).
  - Real-time `AudioWorklet` ring buffer with linear resampling and adaptive clock-drift compensation for glitch-free playback.
- **Auto-Viewport, Live DPI Scaling &amp; Split-Screen App Pairs:** Automatically adapts the phone's aspect ratio (`wm size`), rotation (`Auto` | `Landscape` | `Portrait`), and UI density (`Normal` | `Medium 280` | `Compact 230`) to fill the browser stage with zero black bars, plus one-tap **Split-Screen App Pairs** (e.g. `Waze + Music`) in **★ Favorites**—all cleanly reset on disconnect.
- **Thermal &amp; Car-Ready Cockpit:** Automatic physical OLED screen dimming while projecting (keeps the phone cool on wireless car chargers), live battery &amp; temperature telemetry (`⚡% · °C`) in the web dock, optional auto-start on charger, true immersive fullscreen, keep-screen-awake across all apps, and automatic wake-on-connect.
- **Installable PWA &amp; Universal APK:** Standalone fullscreen web app (`manifest.webmanifest`, `sw.js`, resize-aware splash screen) + editable **Portal URL** right inside Android Settings so you can download the prebuilt APK from **GitHub Releases** without compiling anything.
- **9 Languages Included:** Automatic locale detection + live in-app **Language selector** synced to the car browser (`English`, `Español`, `Français`, `Deutsch`, `Italiano`, `Português`, `Nederlands`, `Norsk`, `中文`).
- **Privacy First:** Pairing uses a 256-bit device secret and 60-second one-time pairing codes. Only tiny (~2 KB) SDP/ICE signaling messages touch your own Cloudflare Pages portal; video, audio, and touch stay P2P.

---

## Standard vs. Root Mode

CarBeam works out of the box on stock Android, and automatically unlocks extra system capabilities if Magisk root is available (root-only options are clearly badged in Settings):

| Capability | Stock Android (No Root) | Rooted Android (Magisk) |
| :--- | :--- | :--- |
| **iPad / PC / Tablet over Hotspot** | Direct LAN P2P | Direct LAN P2P |
| **Tesla Browser over Hotspot** | Requires optional TURNS `:443` fallback *(Tesla blocks RFC1918 LAN IPs)* | **Direct Pure LAN P2P** *(injects `100.64.0.1` / `240.3.3.3` on Hotspot interface)* |
| **Browser Audio Routing** | `AudioPlaybackCapture` *(compatible apps)* | **100% System Audio (`REMOTE_SUBMIX`)** + automatic phone speaker mute &amp; 100% digital headroom |
| **Browser Viewport &amp; DPI Scaling** | Native phone aspect ratio &amp; DPI | **Exact edge-to-edge match** (`wm size` + `wm density` + `noCutout`, auto-reset on disconnect) |
| **Split-Screen App Pairs** | Single-screen apps | **One-tap split-screen pairs** (`Waze + Music`, etc.) alongside normal single-screen apps |
| **OLED Screen Dimming** | Normal brightness | **Dims physical screen to 1/255** while projecting (full-brightness capture, auto-restored on disconnect) |

> **Why Root is strongly recommended for Tesla (Pure LAN vs. TURN):**
> - **iPad / PC / Tablet:** Always runs **100% direct LAN P2P** with **no root** and **no TURN server**.
> - **Tesla without Root:** Tesla's browser blocks direct connections to private RFC1918 Hotspot IPs (`192.168.x.x` / `10.x.x.x`), so **a non-rooted phone requires a TURN `:443` relay server** (extra setup, higher latency, and cellular data usage for video).
> - **Tesla with Root (Magisk):** CarBeam automatically binds non-RFC1918 addresses on the Hotspot interface, unlocking **100% Pure Local LAN P2P (`< 15 ms`) with ZERO TURN servers and ZERO cellular video traffic**—which is why a dedicated rooted secondary car phone is the recommended setup ([`docs/ROOT_MODE.md`](docs/ROOT_MODE.md)).

> **Note on DRM apps:** CarBeam strictly respects Android's `FLAG_SECURE` / Widevine DRM protections and does not bypass streaming platform copy protection.

---

## Quick Start (No Coding Required — 3 Minutes)

### 1. Deploy Your Own Free Web Portal (No Custom Domain Needed!)

Every user hosts their own private signaling portal on **Cloudflare Pages** (**100% free, no credit card, and no custom domain required** — Cloudflare automatically gives you a permanent, trusted HTTPS URL like `https://<your-project>.pages.dev`; binding a custom domain is completely optional).

> **Why a free HTTPS URL instead of a local IP (`http://192.168.x.x`)?** Modern car and tablet browsers (Tesla Chromium, Safari/iPadOS) require a trusted **HTTPS Secure Context** to enable `AudioWorklet` (real-time Hi-Fi browser audio) and PWA installation, and hotspot IPs change between sessions. Your `*.pages.dev` portal only handles the tiny (~2 KB) WebRTC handshake—all video, audio, and touch traffic stays **direct P2P over your local Wi-Fi Hotspot**.

👉 **Follow the step-by-step guide: [`docs/SELF_HOST_PORTAL.md`](docs/SELF_HOST_PORTAL.md)**

### 2. Install the CarBeam APK

- **Easiest:** Download `carbeam-v*.apk` from the **[GitHub Releases](../../releases)** page onto your Android phone (Android 10+ / API 29+) and tap to install *(allow "Install unknown apps" if prompted)*.
- **Or build from source** (requires JDK 17 + Android SDK 35): see [`docs/SETUP_ANDROID.md`](docs/SETUP_ANDROID.md).

### 3. First-Time Setup on Your Phone (One-Time Only)

Open **CarBeam** and go to the **⚙ Settings** tab at the bottom:

1. **Set your Portal URL:** Tap **Web portal (tap to edit)**, paste your Cloudflare Pages URL (e.g. `https://my-carbeam.pages.dev`), and tap **Save**.
2. **Enable Touch Control (Accessibility):** Tap the **Touch Control** tile → find **CarBeam** and turn it **ON** so taps and swipes from the car screen work.
   > **Android 13+ "Restricted setting" tip:** Because the APK is installed outside the Play Store, Android may gray out the Accessibility toggle at first. To unlock it: open **Android Settings → Apps → CarBeam → tap ⋮ (top-right) → Allow restricted settings**, then go back and toggle **CarBeam** ON.
3. **Allow Display Over Other Apps:** Tap the **Landscape / Allow** tile → allow **CarBeam** *(used for rotation lock and keeping the screen awake across all apps)*.
4. **Start Projection:** Tap the **Projection** tile and accept **Start now** *(Android 14+ automatically selects Entire Screen)*. If your phone is rooted with Magisk, tap **Grant** when prompted.
5. **Pair Your Car / Tablet Browser:**
   - Turn on your phone's **Wi-Fi Hotspot** and connect your **Tesla** *(enable **"Remain connected in Drive"** in the Tesla's Wi-Fi settings!)* or **iPad**.
   - Open your `https://my-carbeam.pages.dev` URL in the car/tablet browser.
   - On your phone, tap **Pair browser** (or **New code**) in **⚙ Settings** to generate a 6-character code (valid for 60 s) and enter it in the browser.
   - That's it! Pairing is saved permanently—next time you get in the car, just open the bookmark and it connects automatically.

👉 Full onboarding & troubleshooting guide: **[`docs/SETUP_ANDROID.md`](docs/SETUP_ANDROID.md)**

---

## Documentation

- [`docs/SELF_HOST_PORTAL.md`](docs/SELF_HOST_PORTAL.md) — Step-by-step Cloudflare Pages + KV deployment guide (free `*.pages.dev` URL, optional custom domain, and optional TURN fallback).
- [`docs/SETUP_ANDROID.md`](docs/SETUP_ANDROID.md) — Android permissions, ADB install, PWA setup, and desktop Chrome testing.
- [`docs/ROOT_MODE.md`](docs/ROOT_MODE.md) — Optional Magisk root guide + **Dedicated Car Phone + Daily iPhone/Android setup** (3-link Wi-Fi/Bluetooth architecture & iOS Shortcuts Hotspot auto-wake).
- [`ROADMAP.md`](ROADMAP.md) — Project milestones, architecture decisions, and future backlog.

---

## Troubleshooting (FAQ)

| Issue | Fix |
| :--- | :--- |
| **Accessibility toggle is grayed out ("Restricted setting")** | On Android 13+, open **Android Settings → Apps → CarBeam → ⋮ (top-right) → Allow restricted settings**, then enable **CarBeam** in Accessibility. |
| **Tesla disconnects when shifting into Drive (`D`)** | In your Tesla's Wi-Fi settings for the phone's Hotspot, check **"Remain connected in Drive"**. |
| **Tesla stays stuck on `ICE: checking`** | Tesla's browser blocks direct RFC1918 LAN IPs (`192.168.x.x`). Either root the car phone with Magisk (automatic pure-LAN mode) or configure an optional TURNS `:443` relay in [`docs/SELF_HOST_PORTAL.md`](docs/SELF_HOST_PORTAL.md). |
| **Black screen when browser connects** | The phone is locked behind a PIN/lockscreen. Unlock it once, or on a dedicated car phone (with no personal accounts/cards) set **Screen lock → None**. |
| **YouTube / Spotify audio doesn't play in browser** | Stock Android restricts `AudioPlaybackCapture` for some media apps. Rooting with Magisk automatically unlocks 100% system audio (`REMOTE_SUBMIX`) + phone speaker mute. |

---

## Architecture

```mermaid
flowchart TD
    subgraph PHONE["📱 Android Host — Kotlin · Compose · ForegroundService"]
        direction LR
        P1["🎥 Video & Audio Capture\nMediaProjection H.264 (250ms)\nREMOTE_SUBMIX 48 kHz / Fallback"]
        P2["👆 Touch & Root Helpers\nAccessibility (Drag & 2-Finger Pinch)\nLAN · Viewport/DPI · Dim · Split · Apps"]
        P3["🔐 WebRtcStreamer & Pairing\nlibwebrtc · DataChannels\n256-bit Secret · 60s Codes"]
    end

    N1["⚡ WebRTC LAN P2P (Media)\nH.264 Video + 48 kHz Audio\nOptional TURNS :443"]
    N2["⚡ WebRTC DataChannel\nTouch · Pinch · Viewport\nTelemetry & Language"]
    N3["☁️ Cloudflare Pages + KV\nSDP/ICE Handshake (~2 KB)\nFree *.pages.dev"]

    subgraph CAR["🚗 Car / Tablet Browser — Tesla Chromium · Safari iPadOS · PWA"]
        direction LR
        C1["🖥️ Canvas + AudioWorklet\nMediaStreamTrackProcessor (Drive-safe)\nplayoutDelayHint=0 · Adaptive 60 ms"]
        C2["🎛️ Unified Cockpit & Touch\nTouch/Pinch Input · Clock · LIVE LAN\nBattery/Temp · Audio · Tabs · 9 Langs"]
    end

    P1 ==> N1 ==> C1
    C2 <--> N2 <--> P2
    P3 <--> N3 <--> C2

    classDef phone fill:#131926,stroke:#3B82F6,stroke-width:2px,color:#F1F5F9
    classDef p2p fill:#172554,stroke:#38BDF8,stroke-width:2px,color:#F1F5F9
    classDef sig fill:#1E293B,stroke:#F59E0B,stroke-width:2px,color:#F1F5F9
    classDef car fill:#102A1C,stroke:#22C55E,stroke-width:2px,color:#F1F5F9

    class P1,P2,P3 phone
    class N1,N2 p2p
    class N3 sig
    class C1,C2 car
```

---

## License

Released under the [MIT License](LICENSE).
