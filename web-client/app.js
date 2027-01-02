(() => {
  const STORAGE_KEY = 'carbeam_device_id_v1';
  const SIGNAL_URL = '/api/signal';

  const i18n = window.CarBeamI18n || { lang: 'en', t: (k) => k, applyDom: () => {} };
  i18n.applyDom();

  const videoEl = document.getElementById('aaVideo');
  const canvasEl = document.getElementById('aaCanvas');
  const canvasCtx = canvasEl ? canvasEl.getContext('2d', { alpha: false, desynchronized: true }) : null;
  const useCanvasVideo = Boolean(canvasEl && canvasCtx && typeof window.MediaStreamTrackProcessor === 'function');
  const activeMediaEl = useCanvasVideo ? canvasEl : videoEl;
  if (useCanvasVideo) {
    videoEl.classList.add('hidden');
    canvasEl.classList.remove('hidden');
  }
  let canvasFrameReader = null;
  let canvasVideoW = 0;
  let canvasVideoH = 0;
  const pairOverlay = document.getElementById('pairOverlay');
  const pairForm = document.getElementById('pairForm');
  const pairInput = document.getElementById('pairInput');
  const pairError = document.getElementById('pairError');
  const statusOverlay = document.getElementById('statusOverlay');
  const statusText = document.getElementById('statusText');
  const clockTime = document.getElementById('clockTime');
  const clockDate = document.getElementById('clockDate');
  const livePill = document.getElementById('livePill');
  const liveText = document.getElementById('liveText');
  const telemetryPill = document.getElementById('telemetryPill');
  const telemetryText = document.getElementById('telemetryText');

  let pc = null;
  let controlChannel = null;
  let audioChannel = null;
  let audioCtx = null;
  let audioWorkletNode = null;
  let audioWorkletLoading = false;
  let audioNextTime = 0;
  let audioToBrowser = false;
  let lowLatencyVideo = localStorage.getItem('carbeam_low_latency_video') !== '0';
  let adaptiveAudioBuffer = localStorage.getItem('carbeam_adaptive_audio') !== '0';
  let viewportResizeTimer = null;
  let revealSettleTimer = null;
  let revealFallbackTimer = null;
  let connecting = false;
  let reconnectTimer = null;
  let disconnectGraceTimer = null;
  let keepaliveTimer = null;
  let connectedSinceMs = null;
  let routeMode = '';
  let autoRetryCount = 0;
  let lanFallbackTimer = null;
  const MAX_AUTO_RETRIES = 3;

  function updateClockAndLive() {
    const now = new Date();
    const hh = String(now.getHours()).padStart(2, '0');
    const mm = String(now.getMinutes()).padStart(2, '0');
    clockTime.textContent = `${hh}:${mm}`;
    clockDate.textContent = now.toLocaleDateString(i18n.lang || undefined, {
      weekday: 'short',
      day: 'numeric',
      month: 'short'
    });

    if (connectedSinceMs !== null) {
      const sec = Math.max(0, Math.floor((Date.now() - connectedSinceMs) / 1000));
      const h = Math.floor(sec / 3600);
      const m = Math.floor((sec % 3600) / 60);
      const s = sec % 60;
      const fmt = h > 0
        ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
        : `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
      const routeTag = routeMode ? ` · ${routeMode}` : '';
      livePill.classList.add('online');
      liveText.textContent = `${i18n.t('live')} ${fmt}${routeTag}`;
    } else {
      livePill.classList.remove('online');
      liveText.textContent = i18n.t('standby');
    }
  }

  setInterval(updateClockAndLive, 1000);
  updateClockAndLive();

  function clearRevealTimers() {
    if (revealSettleTimer) {
      clearTimeout(revealSettleTimer);
      revealSettleTimer = null;
    }
    if (revealFallbackTimer) {
      clearTimeout(revealFallbackTimer);
      revealFallbackTimer = null;
    }
  }

  function currentVideoW() {
    return useCanvasVideo ? canvasVideoW : videoEl.videoWidth;
  }

  function currentVideoH() {
    return useCanvasVideo ? canvasVideoH : videoEl.videoHeight;
  }

  function revealWhenViewportReady(peer) {
    const vw = currentVideoW();
    const vh = currentVideoH();
    if (pc !== peer || vw === 0 || vh === 0) return;
    if (connectedSinceMs !== null) return;

    const stage = document.querySelector('.stage');
    const stageW = stage ? (stage.clientWidth || window.innerWidth) : window.innerWidth;
    const stageH = stage ? (stage.clientHeight || (window.innerHeight - 54)) : (window.innerHeight - 54);
    const stageAspect = stageW / Math.max(1, stageH);
    const videoAspect = vw / Math.max(1, vh);
    const diff = Math.abs(videoAspect - stageAspect) / Math.max(0.1, stageAspect);

    if (diff <= 0.14) {
      if (revealFallbackTimer) {
        clearTimeout(revealFallbackTimer);
        revealFallbackTimer = null;
      }
      if (!revealSettleTimer) {
        revealSettleTimer = setTimeout(() => {
          revealSettleTimer = null;
          if (pc === peer && currentVideoW() > 0) {
            markOnline();
          }
        }, 220);
      }
    } else {
      showStatusScreen(i18n.t('status_adjusting'));
      if (!revealFallbackTimer) {
        revealFallbackTimer = setTimeout(() => {
          revealFallbackTimer = null;
          if (pc === peer && currentVideoW() > 0 && connectedSinceMs === null) {
            markOnline();
          }
        }, 2600);
      }
    }
  }

  function markOnline() {
    clearRevealTimers();
    if (lanFallbackTimer) {
      clearTimeout(lanFallbackTimer);
      lanFallbackTimer = null;
    }
    if (connectedSinceMs === null) {
      connectedSinceMs = Date.now();
    }
    autoRetryCount = 0;
    updateClockAndLive();
    hideOverlays();
  }

  function markOffline() {
    clearRevealTimers();
    connectedSinceMs = null;
    routeMode = '';
    if (telemetryPill) telemetryPill.classList.add('hidden');
    updateClockAndLive();
  }

  function updateTelemetryUi(msg) {
    if (!telemetryPill || !telemetryText) return;
    const pct = typeof msg.batteryPct === 'number' ? msg.batteryPct : -1;
    const temp = typeof msg.tempC === 'number' ? msg.tempC : null;
    const bolt = msg.charging ? '⚡' : '🔋';
    const parts = [];
    if (pct >= 0) parts.push(`${bolt}${pct}%`);
    if (temp !== null && temp > 0) parts.push(`${Math.round(temp)}°C`);
    if (parts.length === 0) return;
    telemetryText.textContent = parts.join(' · ');
    const isWarn = (temp !== null && temp >= 42) || (pct >= 0 && pct <= 15 && !msg.charging);
    telemetryPill.classList.toggle('warn', isWarn);
    telemetryPill.classList.remove('hidden');
  }

  async function refreshRouteMode() {
    if (!pc) return;
    try {
      const stats = await pc.getStats();
      let selectedPair = null;
      const remotes = new Map();
      stats.forEach((r) => {
        if (r.type === 'remote-candidate') remotes.set(r.id, r);
        if (r.type === 'candidate-pair' && (r.selected || r.state === 'succeeded') && r.nominated) {
          selectedPair = r;
        }
      });
      if (selectedPair) {
        const rem = remotes.get(selectedPair.remoteCandidateId);
        if (rem && rem.candidateType) {
          routeMode = rem.candidateType === 'relay' ? 'RELAY' : 'LAN';
          updateClockAndLive();
        }
      }
    } catch (_) {}
  }

  function getDeviceId() {
    return localStorage.getItem(STORAGE_KEY) || '';
  }

  function showPairScreen() {
    statusOverlay.classList.add('hidden');
    pairOverlay.classList.remove('hidden');
    pairError.classList.add('hidden');
    pairInput.value = '';
    setTimeout(() => pairInput.focus(), 50);
  }

  function summarizeCandidates(sdp) {
    if (!sdp) return '0';
    const cands = sdp.split(/\r?\n/)
      .filter((l) => l.startsWith('a=candidate:'))
      .map((l) => {
        const p = l.split(' ');
        // p[2]=proto, p[4]=ip, p[5]=port, p[7]=type
        return `${p[2] || '?'}:${p[4] || '?'}:${p[5] || '?'}(${p[7] || '?'})`;
      });
    return `${cands.length} [${cands.slice(0, 4).join(', ')}]`;
  }

  function showStatusScreen(message) {
    pairOverlay.classList.add('hidden');
    statusOverlay.classList.remove('hidden');
    statusText.textContent = message;
  }

  function hideOverlays() {
    pairOverlay.classList.add('hidden');
    statusOverlay.classList.add('hidden');
  }

  async function postSignal(payload) {
    const res = await fetch(SIGNAL_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
    const text = await res.text();
    try {
      return JSON.parse(text);
    } catch (_) {
      throw new Error(`HTTP ${res.status} en ${payload.action}: ${text.slice(0, 80)}`);
    }
  }

  function randomSessionId() {
    const arr = new Uint8Array(12);
    crypto.getRandomValues(arr);
    return Array.from(arr, (b) => b.toString(16).padStart(2, '0')).join('');
  }

  function clearTimers() {
    if (reconnectTimer) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    if (disconnectGraceTimer) {
      clearTimeout(disconnectGraceTimer);
      disconnectGraceTimer = null;
    }
    if (keepaliveTimer) {
      clearInterval(keepaliveTimer);
      keepaliveTimer = null;
    }
    if (lanFallbackTimer) {
      clearTimeout(lanFallbackTimer);
      lanFallbackTimer = null;
    }
  }

  const IMA_INDEX_TABLE = [-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8];
  const IMA_STEP_TABLE = [
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
    34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
    157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
    724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
    3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
    15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
  ];

  function ensureAudioContext() {
    if (!audioCtx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      if (AC) audioCtx = new AC();
    }
    if (audioCtx && audioCtx.state === 'suspended') {
      audioCtx.resume().catch(() => {});
    }
    if (audioCtx && audioCtx.audioWorklet && !audioWorkletNode && !audioWorkletLoading) {
      audioWorkletLoading = true;
      audioCtx.audioWorklet.addModule('/audio-worklet.js?v=34')
        .then(() => {
          if (!audioCtx || audioWorkletNode) return;
          const node = new AudioWorkletNode(audioCtx, 'carbeam-audio-processor', {
            numberOfInputs: 0,
            numberOfOutputs: 1,
            outputChannelCount: [2]
          });
          node.connect(audioCtx.destination);
          node.port.postMessage({ type: 'config', adaptive: adaptiveAudioBuffer });
          audioWorkletNode = node;
        })
        .catch(() => {
          audioWorkletLoading = false;
        });
    }
    return audioCtx;
  }

  function updateAudioButtonUi() {
    const btn = document.getElementById('btnAudioMute');
    if (!btn) return;
    btn.textContent = audioToBrowser ? '🔊' : '🔇';
    btn.title = audioToBrowser ? i18n.t('audio_on_browser') : i18n.t('audio_on_phone');
    btn.classList.toggle('dock-btn-primary', audioToBrowser);
  }

  function detectClientLabel() {
    const ua = navigator.userAgent || '';
    if (/Tesla/i.test(ua)) return 'Tesla Browser';
    const isIpad = /iPad/i.test(ua) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
    if (isIpad) return 'iPad (Safari)';
    if (/iPhone/i.test(ua)) return 'iPhone (Safari)';
    if (/Android/i.test(ua)) return 'Android Browser';
    if (/Edg\//i.test(ua)) return 'Desktop Edge';
    if (/Chrome\//i.test(ua)) return 'Desktop Chrome';
    if (/Safari\//i.test(ua)) return 'Mac Safari';
    if (/Firefox\//i.test(ua)) return 'Firefox';
    return 'Web Browser';
  }

  function sendViewportSize() {
    const stage = document.querySelector('.stage');
    if (!stage) return;
    const w = Math.round(stage.clientWidth || window.innerWidth);
    const h = Math.round(stage.clientHeight || (window.innerHeight - 54));
    if (w > 100 && h > 100) {
      sendControl({
        type: 'viewport',
        width: w,
        height: h,
        dpr: Number((window.devicePixelRatio || 1).toFixed(2)),
        clientName: detectClientLabel(),
        renderer: useCanvasVideo ? 'Canvas' : 'Video'
      });
    }
  }

  function decodeAndPlayAudioPacket(arrayBuffer) {
    if (!audioToBrowser) return;
    const ctx = ensureAudioContext();
    if (!ctx || ctx.state !== 'running') return;
    const bytes = new Uint8Array(arrayBuffer);
    if (bytes.length < 8) return;

    const codec = bytes[0];
    const channels = bytes[1] === 2 ? 2 : 1;
    const sampleRate = (bytes[2] || 48) * 1000;
    let left = null;
    let right = null;

    if (codec === 0) {
      // Lossless PCM16LE (stereo or mono)
      const pcmBytes = bytes.length - 4;
      const frameCount = Math.floor(pcmBytes / (2 * channels));
      if (frameCount <= 0) return;
      const dv = new DataView(arrayBuffer, 4);
      if (channels === 2) {
        left = new Float32Array(frameCount);
        right = new Float32Array(frameCount);
        let off = 0;
        for (let i = 0; i < frameCount; i++) {
          left[i] = dv.getInt16(off, true) / 32768;
          right[i] = dv.getInt16(off + 2, true) / 32768;
          off += 4;
        }
      } else {
        left = new Float32Array(frameCount);
        for (let i = 0; i < frameCount; i++) {
          left[i] = dv.getInt16(i * 2, true) / 32768;
        }
      }
    } else if (codec === 1) {
      // IMA-ADPCM mono (header 0..3, state 4..7, nibbles 8..N)
      if (bytes.length < 9) return;
      let predictor = (bytes[4] | (bytes[5] << 8));
      if (predictor >= 32768) predictor -= 65536;
      let index = bytes[6];
      if (index > 88) index = 88;

      const totalSamples = 1 + (bytes.length - 8) * 2;
      left = new Float32Array(totalSamples);
      left[0] = predictor / 32768;
      let sIdx = 1;

      for (let i = 8; i < bytes.length; i++) {
        const b = bytes[i];
        for (let n = 0; n < 2; n++) {
          const code = n === 0 ? (b & 0x0F) : ((b >> 4) & 0x0F);
          const step = IMA_STEP_TABLE[index];
          let vpdiff = step >> 3;
          if (code & 4) vpdiff += step;
          if (code & 2) vpdiff += step >> 1;
          if (code & 1) vpdiff += step >> 2;
          if (code & 8) predictor -= vpdiff; else predictor += vpdiff;
          if (predictor > 32767) predictor = 32767;
          else if (predictor < -32768) predictor = -32768;
          index += IMA_INDEX_TABLE[code];
          if (index < 0) index = 0;
          else if (index > 88) index = 88;
          left[sIdx++] = predictor / 32768;
        }
      }
    } else {
      return;
    }

    // Primary path: continuous real-time AudioWorklet ring buffer (zero clicks / zero main-thread jitter)
    if (audioWorkletNode) {
      if (right) {
        audioWorkletNode.port.postMessage(
          { left, right, rate: sampleRate },
          [left.buffer, right.buffer]
        );
      } else {
        audioWorkletNode.port.postMessage(
          { left, rate: sampleRate },
          [left.buffer]
        );
      }
      return;
    }

    // Fallback if AudioWorklet is unavailable
    const buf = ctx.createBuffer(right ? 2 : 1, left.length, sampleRate);
    buf.getChannelData(0).set(left);
    if (right) buf.getChannelData(1).set(right);
    const src = ctx.createBufferSource();
    src.buffer = buf;
    src.connect(ctx.destination);
    const now = ctx.currentTime;
    if (audioNextTime < now + 0.015 || audioNextTime > now + 0.28) {
      audioNextTime = now + 0.10;
    }
    src.start(audioNextTime);
    audioNextTime += buf.duration;
  }

  function closePeer() {
    clearTimers();
    markOffline();
    const oldPc = pc;
    pc = null;
    try { controlChannel?.close(); } catch (_) {}
    controlChannel = null;
    try { audioChannel?.close(); } catch (_) {}
    audioChannel = null;
    audioNextTime = 0;
    try { audioWorkletNode?.port.postMessage({ type: 'reset' }); } catch (_) {}
    try { canvasFrameReader?.cancel(); } catch (_) {}
    canvasFrameReader = null;
    canvasVideoW = 0;
    canvasVideoH = 0;
    videoEl.onplaying = null;
    videoEl.onresize = null;
    try { videoEl.srcObject = null; } catch (_) {}
    if (oldPc) {
      oldPc.oniceconnectionstatechange = null;
      oldPc.ontrack = null;
      try { oldPc.close(); } catch (_) {}
    }
  }

  function waitForIceComplete(peer, timeoutMs = 1800) {
    return new Promise((resolve) => {
      if (peer.iceGatheringState === 'complete') {
        resolve();
        return;
      }
      const timer = setTimeout(resolve, timeoutMs);
      peer.addEventListener('icegatheringstatechange', () => {
        if (peer.iceGatheringState === 'complete') {
          clearTimeout(timer);
          resolve();
        }
      });
    });
  }

  async function connectWebRtc(useRelayFallback = false) {
    const deviceId = getDeviceId();
    if (!deviceId) {
      showPairScreen();
      return;
    }
    if (connecting) return;
    connecting = true;

    closePeer();
    const lanOnly = !useRelayFallback;
    showStatusScreen(lanOnly ? 'Conectando por LAN local...' : 'Conectando vía relay...');

    let step = 'init';
    try {
      step = 'ice-config';
      let iceServers = [];
      if (!lanOnly) {
        iceServers = [{ urls: ['stun:stun.cloudflare.com:3478', 'stun:stun.l.google.com:19302'] }];
        try {
          const cfg = await postSignal({ action: 'ice_config', deviceId });
          if (cfg.ok && Array.isArray(cfg.iceServers) && cfg.iceServers.length > 0) {
            iceServers = cfg.iceServers;
          }
        } catch (_) {}
      }

      step = 'new-pc';
      const peer = new RTCPeerConnection({ iceServers });
      pc = peer;

      step = 'add-transceiver';
      peer.addTransceiver('video', { direction: 'recvonly' });

      step = 'create-dc';
      const dc = peer.createDataChannel('control', { ordered: true });
      controlChannel = dc;
      const audioDcInit = adaptiveAudioBuffer
        ? { ordered: false, maxRetransmits: 0 }
        : { ordered: true, maxRetransmits: 2 };
      const ac = peer.createDataChannel('audio', audioDcInit);
      ac.binaryType = 'arraybuffer';
      ac.onmessage = (ev) => {
        if (ev.data instanceof ArrayBuffer) {
          decodeAndPlayAudioPacket(ev.data);
        }
      };
      audioChannel = ac;
      dc.onmessage = (ev) => {
        try {
          const msg = JSON.parse(ev.data);
          if (msg && msg.type === 'audioState') {
            audioToBrowser = !!msg.enabled;
            if (audioToBrowser) ensureAudioContext();
            updateAudioButtonUi();
          } else if (msg && msg.type === 'telemetry') {
            updateTelemetryUi(msg);
          } else if (msg && msg.type === 'lang') {
            window.CarBeamI18n?.setLang(msg.lang || '');
            updateAudioButtonUi();
            updateClockAndLive();
          } else if (msg && msg.type === 'perfConfig') {
            lowLatencyVideo = Boolean(msg.lowLatencyVideo);
            adaptiveAudioBuffer = Boolean(msg.adaptiveAudioBuffer);
            try {
              localStorage.setItem('carbeam_low_latency_video', lowLatencyVideo ? '1' : '0');
              localStorage.setItem('carbeam_adaptive_audio', adaptiveAudioBuffer ? '1' : '0');
            } catch (_) {}
            applyVideoPlayoutHint(peer);
            try {
              audioWorkletNode?.port.postMessage({ type: 'config', adaptive: adaptiveAudioBuffer });
            } catch (_) {}
          }
        } catch (_) {}
      };
      dc.onopen = () => {
        sendViewportSize();
        if (keepaliveTimer) clearInterval(keepaliveTimer);
        keepaliveTimer = setInterval(() => {
          if (dc.readyState === 'open') {
            dc.send(JSON.stringify({ type: 'ping' }));
            refreshRouteMode();
          }
        }, 4000);
        setTimeout(refreshRouteMode, 1200);
      };

      function applyVideoPlayoutHint(targetPeer) {
        if (!targetPeer || typeof targetPeer.getReceivers !== 'function') return;
        for (const receiver of targetPeer.getReceivers()) {
          if (receiver.track && receiver.track.kind === 'video') {
            try {
              if ('playoutDelayHint' in receiver) {
                receiver.playoutDelayHint = lowLatencyVideo ? 0 : undefined;
              }
              if ('jitterBufferTarget' in receiver) {
                receiver.jitterBufferTarget = lowLatencyVideo ? 0 : null;
              }
            } catch (_) {}
          }
        }
      }

      peer.ontrack = (event) => {
        if (pc !== peer) return;
        applyVideoPlayoutHint(peer);
        if (useCanvasVideo && event.track && event.track.kind === 'video') {
          try { canvasFrameReader?.cancel(); } catch (_) {}
          const processor = new MediaStreamTrackProcessor({ track: event.track });
          const reader = processor.readable.getReader();
          canvasFrameReader = reader;
          (async () => {
            try {
              while (pc === peer) {
                const { value: frame, done } = await reader.read();
                if (done || !frame) break;
                const fw = frame.displayWidth || frame.codedWidth || 0;
                const fh = frame.displayHeight || frame.codedHeight || 0;
                if (fw > 0 && fh > 0) {
                  const resized = (fw !== canvasVideoW || fh !== canvasVideoH);
                  if (resized) {
                    canvasVideoW = fw;
                    canvasVideoH = fh;
                    canvasEl.width = fw;
                    canvasEl.height = fh;
                  }
                  canvasCtx.drawImage(frame, 0, 0, fw, fh);
                  if (resized || connectedSinceMs === null) {
                    revealWhenViewportReady(peer);
                  }
                }
                frame.close();
              }
            } catch (_) {}
          })();
          return;
        }
        const stream = event.streams?.[0] || new MediaStream([event.track]);
        videoEl.srcObject = stream;
        videoEl.play().catch(() => {});
      };

      videoEl.onplaying = () => {
        if (pc === peer && videoEl.videoWidth > 0) {
          revealWhenViewportReady(peer);
        }
      };

      videoEl.onresize = () => {
        if (pc === peer && videoEl.videoWidth > 0) {
          revealWhenViewportReady(peer);
        }
      };

      let offerCandInfo = '';
      let answerCandInfo = '';

      peer.oniceconnectionstatechange = () => {
        if (pc !== peer) return;
        const st = peer.iceConnectionState;
        if (st === 'checking') {
          if (connectedSinceMs === null) {
            showStatusScreen(`Negociando P2P (ICE: checking) | T:${offerCandInfo} | M:${answerCandInfo}`);
          }
        } else if (st === 'connected' || st === 'completed') {
          if (reconnectTimer) {
            clearTimeout(reconnectTimer);
            reconnectTimer = null;
          }
          if (disconnectGraceTimer) {
            clearTimeout(disconnectGraceTimer);
            disconnectGraceTimer = null;
          }
          if (!useCanvasVideo) videoEl.play().catch(() => {});
          if (currentVideoW() > 0) {
            revealWhenViewportReady(peer);
          } else {
            showStatusScreen(i18n.t('status_waiting_video'));
            setTimeout(() => {
              if (pc === peer && currentVideoW() === 0) {
                const dcState = controlChannel ? controlChannel.readyState : 'none';
                showStatusScreen(`P2P (${peer.iceConnectionState} / DC:${dcState})`);
              }
            }, 4000);
          }
        } else if (st === 'disconnected') {
          if (!disconnectGraceTimer) {
            disconnectGraceTimer = setTimeout(() => {
              disconnectGraceTimer = null;
              if (pc === peer && peer.iceConnectionState === 'disconnected') {
                markOffline();
                showStatusScreen(i18n.t('status_interrupted'));
                scheduleReconnect(1000);
              }
            }, 6000);
          }
        } else if (st === 'failed' || st === 'closed') {
          markOffline();
          if (lanOnly) {
            showStatusScreen(i18n.t('status_lan_fallback'));
            connecting = false;
            connectWebRtc(true);
          } else {
            showStatusScreen(`Sin ruta P2P (ICE: ${st}). Verifica que CarBeam esté proyectando.`);
            scheduleReconnect(2500);
          }
        }
      };

      step = 'create-offer';
      const offer = await peer.createOffer();
      step = 'set-local-offer';
      await peer.setLocalDescription(offer);
      step = 'ice-gather';
      await waitForIceComplete(peer, lanOnly ? 1500 : 3000);

      step = 'post-offer';
      offerCandInfo = summarizeCandidates(peer.localDescription.sdp);
      const sessionId = randomSessionId();
      const offerResp = await postSignal({
        action: 'offer',
        deviceId,
        sessionId,
        sdp: peer.localDescription.sdp,
        lanOnly
      });

      if (!offerResp.ok) {
        throw new Error(offerResp.error || 'Error de señalización');
      }

      showStatusScreen(i18n.t('status_waiting_phone'));

      let answered = false;
      for (let attempt = 0; attempt < 24; attempt++) {
        if (pc !== peer) return;
        await new Promise((r) => setTimeout(r, 600));
        step = 'poll-answer';
        const ansResp = await postSignal({
          action: 'poll_answer',
          deviceId,
          sessionId
        });
        if (ansResp.ok && ansResp.hasAnswer && ansResp.sdp) {
          answerCandInfo = summarizeCandidates(ansResp.sdp);
          step = 'set-remote-answer';
          await peer.setRemoteDescription({ type: 'answer', sdp: ansResp.sdp });
          answered = true;
          break;
        }
      }

      if (!answered) {
        showStatusScreen('El teléfono no respondió. Verifica que CarBeam esté proyectando.');
        scheduleReconnect(2500);
      } else if (connectedSinceMs === null) {
        showStatusScreen(
          lanOnly
            ? `Negociando LAN local... (ICE:${peer.iceConnectionState})`
            : `ICE:${peer.iceConnectionState} | T:${offerCandInfo} | M:${answerCandInfo}`
        );
        if (lanOnly) {
          lanFallbackTimer = setTimeout(() => {
            lanFallbackTimer = null;
            if (pc === peer && connectedSinceMs === null) {
              connecting = false;
              connectWebRtc(true);
            }
          }, 10000);
        }
      }
    } catch (err) {
      showStatusScreen(`[${step}] ${err?.message || 'Error al conectar'}`);
      scheduleReconnect(3000);
    } finally {
      connecting = false;
    }
  }

  function scheduleReconnect(delayMs) {
    if (reconnectTimer) clearTimeout(reconnectTimer);
    if (document.hidden) {
      showStatusScreen('En pausa en segundo plano. Pulsa Reintentar para reconectar.');
      return;
    }
    if (autoRetryCount >= MAX_AUTO_RETRIES) {
      showStatusScreen(i18n.t('status_disconnected_other'));
      return;
    }
    autoRetryCount++;
    reconnectTimer = setTimeout(() => {
      if (getDeviceId() && !document.hidden) connectWebRtc();
    }, delayMs);
  }

  function sendControl(obj) {
    if (controlChannel && controlChannel.readyState === 'open') {
      controlChannel.send(JSON.stringify(obj));
    }
  }

  function getVideoContentRect() {
    const rect = activeMediaEl.getBoundingClientRect();
    const vw = currentVideoW() || rect.width;
    const vh = currentVideoH() || rect.height;
    if (!vw || !vh || !rect.width || !rect.height) return null;

    const containerRatio = rect.width / rect.height;
    const videoRatio = vw / vh;

    let drawW, drawH, offsetX, offsetY;
    if (videoRatio > containerRatio) {
      drawW = rect.width;
      drawH = rect.width / videoRatio;
      offsetX = rect.left;
      offsetY = rect.top + (rect.height - drawH) / 2;
    } else {
      drawH = rect.height;
      drawW = rect.height * videoRatio;
      offsetX = rect.left + (rect.width - drawW) / 2;
      offsetY = rect.top;
    }
    return { left: offsetX, top: offsetY, width: drawW, height: drawH };
  }

  function normalizeClientPoint(clientX, clientY) {
    const box = getVideoContentRect();
    if (!box) return null;
    if (
      clientX < box.left || clientX > box.left + box.width ||
      clientY < box.top || clientY > box.top + box.height
    ) {
      return null;
    }
    const nx = Math.min(1, Math.max(0, (clientX - box.left) / box.width));
    const ny = Math.min(1, Math.max(0, (clientY - box.top) / box.height));
    return { x: Number(nx.toFixed(4)), y: Number(ny.toFixed(4)) };
  }

  function sendTouch(action, ev) {
    const pt = normalizeClientPoint(ev.clientX, ev.clientY);
    if (!pt) return;
    sendControl({
      type: 'touch',
      action,
      x: pt.x,
      y: pt.y
    });
  }

  function sendPinch(action, p1, p2) {
    const n1 = normalizeClientPoint(p1.clientX, p1.clientY);
    const n2 = normalizeClientPoint(p2.clientX, p2.clientY);
    if (!n1 || !n2) return;
    sendControl({
      type: 'pinch',
      action,
      x1: n1.x,
      y1: n1.y,
      x2: n2.x,
      y2: n2.y
    });
  }

  const activePointers = new Map();
  let pointerDown = false;
  let pinchActive = false;
  let ignoreUntilAllUp = false;
  let pendingMoveEv = null;
  let moveRafId = null;
  let pinchRafId = null;

  function flushPendingMove() {
    moveRafId = null;
    if (pointerDown && !pinchActive && pendingMoveEv) {
      const ev = pendingMoveEv;
      pendingMoveEv = null;
      sendTouch('move', ev);
    }
  }

  function flushPendingPinch() {
    pinchRafId = null;
    if (pinchActive && activePointers.size >= 2) {
      const pts = Array.from(activePointers.values());
      sendPinch('move', pts[0], pts[1]);
    }
  }

  activeMediaEl.addEventListener('pointerdown', (e) => {
    ensureAudioContext();
    if (!useCanvasVideo && videoEl.paused && videoEl.srcObject) {
      videoEl.play().catch(() => {});
    }
    try { activeMediaEl.setPointerCapture(e.pointerId); } catch (_) {}
    activePointers.set(e.pointerId, { clientX: e.clientX, clientY: e.clientY });

    if (activePointers.size === 1 && !ignoreUntilAllUp) {
      pointerDown = true;
      pinchActive = false;
      pendingMoveEv = null;
      sendTouch('down', e);
    } else if (activePointers.size === 2) {
      if (pointerDown) {
        if (moveRafId !== null) {
          cancelAnimationFrame(moveRafId);
          moveRafId = null;
        }
        pendingMoveEv = null;
        pointerDown = false;
        sendTouch('cancel', e);
      }
      pinchActive = true;
      ignoreUntilAllUp = true;
      const pts = Array.from(activePointers.values());
      sendPinch('start', pts[0], pts[1]);
    }
  });

  activeMediaEl.addEventListener('pointermove', (e) => {
    if (!activePointers.has(e.pointerId)) return;
    activePointers.set(e.pointerId, { clientX: e.clientX, clientY: e.clientY });

    if (pinchActive && activePointers.size >= 2) {
      if (pinchRafId === null) {
        pinchRafId = requestAnimationFrame(flushPendingPinch);
      }
    } else if (pointerDown && !ignoreUntilAllUp) {
      pendingMoveEv = e;
      if (moveRafId === null) {
        moveRafId = requestAnimationFrame(flushPendingMove);
      }
    }
  });

  function handlePointerRelease(e, actionName) {
    if (!activePointers.has(e.pointerId)) return;
    const prevPts = Array.from(activePointers.values());
    activePointers.delete(e.pointerId);

    if (pinchActive && activePointers.size < 2) {
      if (pinchRafId !== null) {
        cancelAnimationFrame(pinchRafId);
        pinchRafId = null;
      }
      pinchActive = false;
      if (prevPts.length >= 2) {
        sendPinch('end', prevPts[0], prevPts[1]);
      }
    } else if (pointerDown) {
      if (moveRafId !== null) {
        cancelAnimationFrame(moveRafId);
        moveRafId = null;
      }
      pendingMoveEv = null;
      pointerDown = false;
      sendTouch(actionName, e);
    }

    if (activePointers.size === 0) {
      ignoreUntilAllUp = false;
    }
  }

  activeMediaEl.addEventListener('pointerup', (e) => handlePointerRelease(e, 'up'));
  activeMediaEl.addEventListener('pointercancel', (e) => handlePointerRelease(e, 'cancel'));

  const btnAudioMute = document.getElementById('btnAudioMute');
  updateAudioButtonUi();
  btnAudioMute.addEventListener('click', () => {
    const next = !audioToBrowser;
    if (next) ensureAudioContext();
    audioToBrowser = next;
    updateAudioButtonUi();
    sendControl({ type: 'setAudioToBrowser', enabled: next });
  });

  window.addEventListener('resize', () => {
    if (viewportResizeTimer) clearTimeout(viewportResizeTimer);
    viewportResizeTimer = setTimeout(sendViewportSize, 600);
  });

  document.getElementById('btnFavorites').addEventListener('click', () => {
    sendControl({ type: 'nav', action: 'favorites' });
  });

  document.getElementById('btnAll').addEventListener('click', () => {
    sendControl({ type: 'nav', action: 'all' });
  });

  document.getElementById('btnSettings').addEventListener('click', () => {
    sendControl({ type: 'nav', action: 'settings' });
  });

  document.getElementById('btnRetry').addEventListener('click', () => {
    autoRetryCount = 0;
    connectWebRtc();
  });

  document.getElementById('btnUnpair').addEventListener('click', () => {
    closePeer();
    localStorage.removeItem(STORAGE_KEY);
    showPairScreen();
  });

  pairForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const code = pairInput.value.trim().toUpperCase();
    pairError.classList.add('hidden');
    try {
      const resp = await postSignal({ action: 'pair_claim', code });
      if (!resp.ok || !resp.deviceId) {
        pairError.textContent = resp.error || i18n.t('pair_invalid');
        pairError.classList.remove('hidden');
        return;
      }
      localStorage.setItem(STORAGE_KEY, resp.deviceId);
      connectWebRtc();
    } catch (err) {
      pairError.textContent = i18n.t('pair_net_err');
      pairError.classList.remove('hidden');
    }
  });

  if ('serviceWorker' in navigator) {
    window.addEventListener('load', () => {
      navigator.serviceWorker.register('/sw.js').catch(() => {});
    });
  }

  let deferredInstallPrompt = null;
  const btnInstallPwa = document.getElementById('btnInstallPwa');
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    deferredInstallPrompt = e;
    if (btnInstallPwa) btnInstallPwa.classList.remove('hidden');
  });
  window.addEventListener('appinstalled', () => {
    deferredInstallPrompt = null;
    if (btnInstallPwa) btnInstallPwa.classList.add('hidden');
  });
  if (btnInstallPwa) {
    btnInstallPwa.addEventListener('click', async () => {
      if (!deferredInstallPrompt) return;
      deferredInstallPrompt.prompt();
      try {
        await deferredInstallPrompt.userChoice;
      } catch (_) {}
      deferredInstallPrompt = null;
      btnInstallPwa.classList.add('hidden');
    });
  }

  if (getDeviceId()) {
    connectWebRtc();
  } else {
    showPairScreen();
  }
})();
