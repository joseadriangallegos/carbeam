// Cloudflare Pages Function: /api/signal
// Requires KV namespace binding named SIGNAL_KV in Cloudflare Pages settings.
// Exchanges only tiny SDP/ICE metadata (~2 KB). Video & touch stay 100% local P2P.

const PAIR_TTL_SEC = 60;
const SDP_TTL_SEC = 60;
const TURN_TTL_SEC = 3600;
const FALLBACK_ICE_SERVERS = [
  { urls: ['stun:stun.cloudflare.com:3478', 'stun:stun.l.google.com:19302'] }
];

async function buildCoturnIceServers(env, deviceId) {
  const secret = env.COTURN_SECRET;
  const host = env.COTURN_HOST;
  if (!secret || !host) return null;
  const tlsPort = env.COTURN_TLS_PORT || '443';
  const expiry = Math.floor(Date.now() / 1000) + TURN_TTL_SEC;
  const username = `${expiry}:${deviceId.slice(0, 8)}`;

  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey(
    'raw',
    enc.encode(secret),
    { name: 'HMAC', hash: 'SHA-1' },
    false,
    ['sign']
  );
  const sig = await crypto.subtle.sign('HMAC', key, enc.encode(username));
  const bytes = new Uint8Array(sig);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  const credential = btoa(bin);

  return {
    iceServers: [
      { urls: ['stun:stun.cloudflare.com:3478', 'stun:stun.l.google.com:19302'] },
      {
        urls: [`turns:${host}:${tlsPort}?transport=tcp`],
        username,
        credential
      }
    ],
    hasTurn: true
  };
}

async function fetchIceServers(env, deviceId) {
  const coturn = await buildCoturnIceServers(env, deviceId);
  if (coturn) return coturn;

  const keyId = env.TURN_KEY_ID;
  const apiToken = env.TURN_API_TOKEN;
  if (!keyId || !apiToken) {
    return { iceServers: FALLBACK_ICE_SERVERS, hasTurn: false };
  }
  try {
    const resp = await fetch(
      `https://rtc.live.cloudflare.com/v1/turn/keys/${encodeURIComponent(keyId)}/credentials/generate-ice-servers`,
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiToken}`,
          'Content-Type': 'application/json'
        },
        body: JSON.stringify({ ttl: TURN_TTL_SEC })
      }
    );
    if (!resp.ok) {
      return { iceServers: FALLBACK_ICE_SERVERS, hasTurn: false };
    }
    const data = await resp.json();
    if (Array.isArray(data?.iceServers) && data.iceServers.length > 0) {
      return { iceServers: data.iceServers, hasTurn: true };
    }
  } catch (_) {
    // Fall back to public STUN if Cloudflare TURN API is unreachable
  }
  return { iceServers: FALLBACK_ICE_SERVERS, hasTurn: false };
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'Content-Type': 'application/json',
      'Cache-Control': 'no-store',
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type'
    }
  });
}

function isValidHexSecret(s) {
  return typeof s === 'string' && /^[a-f0-9]{32,128}$/i.test(s);
}

function isValidPairCode(s) {
  return typeof s === 'string' && /^[A-Z0-9]{6}$/.test(s);
}

export async function onRequestOptions() {
  return new Response(null, {
    status: 204,
    headers: {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type'
    }
  });
}

export async function onRequestPost(context) {
  const kv = context.env.SIGNAL_KV;
  if (!kv) {
    return json({ ok: false, error: 'SIGNAL_KV binding not configured in Cloudflare Pages' }, 503);
  }

  let body;
  try {
    body = await context.request.json();
  } catch {
    return json({ ok: false, error: 'Invalid JSON' }, 400);
  }

  const action = body?.action;

  if (action === 'ice_config') {
    const deviceId = String(body.deviceId || '').trim();
    if (!isValidHexSecret(deviceId)) {
      return json({ ok: false, error: 'Invalid deviceId' }, 400);
    }
    const result = await fetchIceServers(context.env, deviceId);
    return json({ ok: true, iceServers: result.iceServers, hasTurn: result.hasTurn });
  }

  if (action === 'pair_register') {
    const code = String(body.code || '').toUpperCase().trim();
    const deviceId = String(body.deviceId || '').trim();
    if (!isValidPairCode(code) || !isValidHexSecret(deviceId)) {
      return json({ ok: false, error: 'Invalid code or deviceId' }, 400);
    }
    await kv.put(`pair:${code}`, JSON.stringify({ deviceId }), { expirationTtl: PAIR_TTL_SEC });
    return json({ ok: true, ttl: PAIR_TTL_SEC });
  }

  if (action === 'pair_claim') {
    const code = String(body.code || '').toUpperCase().trim();
    if (!isValidPairCode(code)) {
      return json({ ok: false, error: 'Invalid code format' }, 400);
    }
    const raw = await kv.get(`pair:${code}`);
    if (!raw) {
      return json({ ok: false, error: 'Código inválido o caducado' }, 404);
    }
    // Strictly one-time use
    await kv.delete(`pair:${code}`);
    const parsed = JSON.parse(raw);
    return json({ ok: true, deviceId: parsed.deviceId });
  }

  if (action === 'offer') {
    const deviceId = String(body.deviceId || '').trim();
    const sessionId = String(body.sessionId || '').trim();
    const sdp = String(body.sdp || '');
    const lanOnly = Boolean(body.lanOnly);
    if (!isValidHexSecret(deviceId) || sessionId.length < 8 || sdp.length < 40) {
      return json({ ok: false, error: 'Invalid offer payload' }, 400);
    }
    await kv.put(`offer:${deviceId}`, JSON.stringify({ sessionId, sdp, lanOnly }), { expirationTtl: SDP_TTL_SEC });
    return json({ ok: true });
  }

  if (action === 'poll_offer') {
    const deviceId = String(body.deviceId || '').trim();
    if (!isValidHexSecret(deviceId)) {
      return json({ ok: false, error: 'Invalid deviceId' }, 400);
    }
    const raw = await kv.get(`offer:${deviceId}`);
    if (!raw) {
      return json({ ok: true, hasOffer: false });
    }
    await kv.delete(`offer:${deviceId}`);
    const parsed = JSON.parse(raw);
    return json({ ok: true, hasOffer: true, sessionId: parsed.sessionId, sdp: parsed.sdp, lanOnly: Boolean(parsed.lanOnly) });
  }

  if (action === 'answer') {
    const deviceId = String(body.deviceId || '').trim();
    const sessionId = String(body.sessionId || '').trim();
    const sdp = String(body.sdp || '');
    if (!isValidHexSecret(deviceId) || sessionId.length < 8 || sdp.length < 40) {
      return json({ ok: false, error: 'Invalid answer payload' }, 400);
    }
    await kv.put(`answer:${deviceId}:${sessionId}`, JSON.stringify({ sdp }), { expirationTtl: SDP_TTL_SEC });
    return json({ ok: true });
  }

  if (action === 'poll_answer') {
    const deviceId = String(body.deviceId || '').trim();
    const sessionId = String(body.sessionId || '').trim();
    if (!isValidHexSecret(deviceId) || sessionId.length < 8) {
      return json({ ok: false, error: 'Invalid poll_answer payload' }, 400);
    }
    const raw = await kv.get(`answer:${deviceId}:${sessionId}`);
    if (!raw) {
      return json({ ok: true, hasAnswer: false });
    }
    await kv.delete(`answer:${deviceId}:${sessionId}`);
    const parsed = JSON.parse(raw);
    return json({ ok: true, hasAnswer: true, sdp: parsed.sdp });
  }

  return json({ ok: false, error: 'Unknown action' }, 400);
}
