# Roadmap — CarBeam

**License:** MIT (free and open-source)  
**Scope:** 100% software-only Android host for car & tablet browsers, zero external hardware required  
**Reference Hardware:** Google Pixel 8 Pro (Android 15–17) + Tesla Chromium Browser + iPadOS Safari

---

## 1. Architectural Rationale (Why Pure Android + WebRTC)

Early prototyping against Android Auto's local Head Unit Server (`127.0.0.1:5277`) confirmed that Android Auto enforces mutual TLS (mTLS) client certificate authentication signed by Google Automotive Link's private CA.

To keep **CarBeam** 100% clean-room, free, and MIT-licensed—without extracting proprietary keys or requiring external dongles—the architecture relies exclusively on public Android APIs and standard WebRTC:

- **Hardware Video Capture:** `MediaProjection` + `VirtualDisplay` (`CarBeamScreenCapturer`), supporting seamless rotation via `VirtualDisplay.resize()`.
- **Real-Time Transport:** WebRTC (`io.getstream:stream-webrtc-android`) with hardware H.264 priority and dedicated `RTCDataChannel`s for control/touch and audio.
- **Bidirectional Touch:** `AccessibilityService` (`dispatchGesture`) mapping normalized browser coordinates `(0..1, 0..1)` to native taps, scrolls, drags, and long presses.
- **Flexible Audio:** Native Bluetooth to the car by default, plus optional full-system Hi-Fi audio streaming to the browser via `AudioWorklet`.

---

## 2. Milestones & Progress

### Phase 0 — Repository Foundation & Reproducible Build ✅
- [x] Project layout (`android-app/`, `web-client/`, `functions/`, `docs/`).
- [x] Reproducible Gradle Wrapper build (JDK 17 + Android SDK 35).

### Phase 1 — Live Hardware Video Streaming to Browser ✅
- [x] Hardware screen capture via `MediaProjection` + `VirtualDisplay`.
- [x] Native WebRTC transport for cross-browser compatibility (Tesla Chromium, iPadOS Safari, Chrome/Edge) without self-signed HTTPS certificate issues.

### Phase 2 — Bidirectional Touch Control & Navigation ✅
- [x] `CarBeamAccessibilityService` (`dispatchGesture`) for tap, drag/scroll, and long-press injection.
- [x] Quick navigation actions from the web dock (`★ Favorites`, `⊞ All Apps`, `⚙ Settings`).
- [x] Live rotation handling without tearing down `VirtualDisplay`.

### Phase 3 — Car Cockpit Launcher & Unified Web Dock ✅
- [x] Built-in car launcher with **★ Favorites** and **⊞ All Apps** tabs, star toggles, drag-and-drop reordering, and automatic refresh of newly installed apps.
- [x] Configurable resolution (`Compact` / `720p` / `1080p`), framerate (`20` / `30` / `60 FPS`), bitrate (`1` / `1.5` / `2.5` / `4 Mbps`), and orientation (`Auto` / `Landscape` / `Portrait`).
- [x] Persistent bottom web dock (clock, date, `● LIVE MM:SS · LAN/RELAY` badge, audio toggle, tab shortcuts) with automatic hiding of the in-app footer while a browser is connected.

### Phase 4 — Tesla Browser Compatibility & Local LAN Networking ✅
- [x] Serverless HTTPS signaling portal on **Cloudflare Pages + KV** (`functions/api/signal.js`) with 256-bit device secrets and 60-second one-time pairing codes.
- [x] Optional self-hosted **TURNS `:443`** fallback (`coturn` + HMAC-SHA1 ephemeral credentials) for non-rooted devices and cellular fallback.
- [x] Empirical networking validation (Phase 4.5):
  - Stock Android 15+ isolates `VpnService` (`tun0`) from Hotspot clients (`ap_br_wlan2`), and Tesla's browser firewall blocks direct RFC1918 LAN targets (`10.x.x.x` / `192.168.x.x`).
  - **Root LAN Mode (`RootLanHelper.kt`):** On Magisk-rooted devices, CarBeam automatically binds non-RFC1918 addresses (`100.64.0.1/32` and `240.3.3.3/32`) directly onto `ap_br_wlan2` with `iptables ACCEPT` and `PROJECT_MEDIA allow`—both at projection start and automatically re-verified on every incoming WebRTC offer so Hotspot restarts never break LAN connectivity. The web client negotiates **LAN-first (10 s)** before falling back to TURN.
  - **Verified live in Tesla (Park):** Connects directly in **`● LIVE · LAN`** with zero cellular video traffic.
- [x] Anti-pixelation LAN tuning: continuous 250 ms `forceFrame()` keepalive on static screens, `isScreencast = false`, 80% LAN bitrate floor, and `x-google-min/start/max-bitrate` SDP injection.

### Phase 4.6 — Full-System Hi-Fi Browser Audio with Automatic Speaker Mute ✅
- [x] **Phone | Browser** audio routing toggle in Settings, synced two-way with the **`🔊 / 🔇`** dock button (`setAudioToBrowser` / `audioState`).
- [x] **3 live-switchable audio quality levels:**
  - `1 · Low` — 24 kHz mono IMA-ADPCM (~96 kbps)
  - `2 · Medium` — 48 kHz mono IMA-ADPCM (~192 kbps)
  - `3 · Maximum` *(default)* — 48 kHz stereo 16-bit lossless PCM (~1.5 Mbps)
- [x] **Root `REMOTE_SUBMIX` capture (`RootAudioHelper.kt`):** Runs as `com.android.shell` (`uid=2000`) at native 48 kHz stereo, capturing 100% of system audio while automatically muting the phone's physical speaker and boosting submix headroom to 100% (restoring original volume before releasing `REMOTE_SUBMIX`). Falls back cleanly to `AudioPlaybackCaptureConfiguration` on non-rooted phones.
- [x] **Real-time `AudioWorklet` player (`web-client/audio-worklet.js`):** Dedicated audio-thread circular ring buffer (110 ms prebuffer), linear resampler, and adaptive clock-drift compensation for glitch-free playback on Safari and Chromium.
- [x] **Verified live in Tesla (Park & Drive — 50+ km road test):** Pure LAN P2P video, touch, Waze, and 48 kHz stereo `AudioWorklet` music playback verified continuously in motion!
- [x] **Tesla Drive-mode `<canvas>` renderer (`web-client/app.js`):** Renders WebRTC `VideoFrame`s directly to `<canvas>` via `MediaStreamTrackProcessor` on Chromium/Tesla so Tesla's `<video>` Drive-pause never interrupts navigation (while automatically falling back to `<video>` on Safari/iPadOS).

### Phase 4.7 — Cockpit Polish, Auto-Viewport, Immersive Mode & PWA ✅
- [x] **True immersive fullscreen:** Hides Android status and navigation bars (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` + `WindowInsets` guard + temporary `noCutout` overlay while projecting).
- [x] **Always-awake & wake-on-connect:** Combined `FLAG_KEEP_SCREEN_ON` overlay + `SCREEN_BRIGHT_WAKE_LOCK` across all apps while projecting, plus `setShowWhenLocked` / `setTurnScreenOn` / `requestDismissKeyguard` on client connect.
- [x] **Auto-Viewport, Auto-Orientation & Live UI DPI Scaling (`RootDisplayHelper.kt` + `OrientationLockManager.kt`):** Matches phone display aspect ratio (`wm size`), rotation (`wm user-rotation`), and live DPI scale (`Normal` / `Media 280` / `Compacta 230` via `wm density`) to the connected browser stage, automatically resetting everything on disconnect.
- [x] **Split-Screen App Pairs & Home Launcher Guard (`RootSplitScreenHelper.kt` + `CarBeamAccessibilityService.kt`):** User-defined double-icon shortcuts in **★ Favorites** that wait for each app to become `topResumedActivity` before invoking Android WMShell (`moveToSideStage`), while keeping normal apps single-screen; plus an automatic home-launcher guard that bounces accidental desktop escapes cleanly back to CarBeam Favorites while a browser is connected.
- [x] **Thermal & Power Management (`RootPowerHelper.kt` + `PowerConnectionReceiver.kt`):** Automatically dims the phone's physical OLED screen to minimum (`1/255`) while projecting (preserving full-brightness capture and auto-restoring brightness on disconnect), live battery & temperature telemetry pill (`⚡% · °C`) in the web dock, optional auto-start on charger, and clear **`SOLO ROOT`** badges in Settings.
- [x] **Compact 3×4+ app grid:** Crisp `48 dp` app icons in `116 dp` adaptive columns.
- [x] **Brand identity, resize-aware splash screen & installable PWA:** High-contrast adaptive vector icon (Android + monochrome + notification + SVG/PNG web), animated splash screen that waits until viewport resize settles, and full PWA support (`manifest.webmanifest`, `sw.js`, `_headers`, 192/512/maskable/180 PNGs, and `⬇ Install` prompt button).

---

### Phase 5 — Unit Tests, GitHub Actions CI & Open-Source Release (`v0.1.0`)
- [x] **Android / Kotlin unit tests (`./gradlew testDebugUnitTest`, pure JVM — no emulator):**
  - `AudioCodecTest`: IMA-ADPCM round-trip (24/48 kHz), 4-byte packet header layout, and continuous step-index state across chunks.
  - `RootDisplayHelperTest`: 16-pixel H.264 alignment and `[1.05, 2.25]` aspect-ratio clamping across viewport edge cases.
  - `SdpMungerTest`: `preferVideoCodecSdp("H264")` payload reordering and `injectVideoBitrateSdp` LAN vs. Relay parameters.
  - `StreamQualityConfigTest`: preference defaults, `OrientationMode.fromPref`, and bitrate conversions.
- [x] **Signaling Function unit tests (`tests/signal.test.mjs`, `node --test`):**
  - Ephemeral `pair_register` → `pair_claim` one-time code flow with in-memory KV mock.
  - Ephemeral HMAC-SHA1 TURN credential generation (`COTURN_SECRET` + `COTURN_HOST`) and STUN fallback.
  - `offer` / `poll_offer` / `answer` / `poll_answer` lifecycle and `lanOnly` flag handling.
- [x] **Web Client & PWA unit tests (`tests/audio-worklet-pwa.test.mjs`, `node --test`):**
  - `CarBeamAudioProcessor` ring buffer: 110 ms prebuffer, linear resampling (24→48 kHz), and clean reset.
  - PWA integrity check: valid `manifest.webmanifest`, presence of all referenced PNG icons, `sw.js`, and `_headers`.
- [x] **GitHub Actions CI (`.github/workflows/ci.yml`):** Runs all JVM + Node unit tests on every push/PR, builds the APK artifact automatically, and attaches release APKs on version tags (`v*`).
- [ ] **Open-Source Release:** Switch repository visibility to public under MIT and publish `v0.2.0` release tag.

---

## 3. Future Backlog (Post-v1.0)
- **Optional external dongle bridge (Linux / Raspberry Pi + Carlinkit CPC200-CCPA):** For users who also want official wired/wireless Apple CarPlay or Android Auto proxied into the same `web-client/` interface.
- **Long-drive resilience:** Automated telemetry and reconnect stress-testing across tunnels, cellular handoffs, and thermal conditions on wireless car chargers.
