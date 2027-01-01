import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { onRequestPost } from '../functions/api/signal.js';

function createMockKv() {
  const store = new Map();
  return {
    async get(key) {
      return store.has(key) ? store.get(key) : null;
    },
    async put(key, value) {
      store.set(key, String(value));
    },
    async delete(key) {
      store.delete(key);
    }
  };
}

async function callSignal(body, env) {
  const req = new Request('https://carbeam.example.com/api/signal', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  });
  const res = await onRequestPost({ request: req, env });
  const json = await res.json();
  return { status: res.status, json };
}

test('pairing flow registers one-time 6-char code and consumes it on claim', async () => {
  const env = { SIGNAL_KV: createMockKv() };
  const deviceId = 'a'.repeat(64);

  const registered = await callSignal({ action: 'pair_register', deviceId, code: 'ABC234' }, env);
  assert.equal(registered.status, 200);
  assert.equal(registered.json.ok, true);
  assert.equal(registered.json.ttl, 60);

  const claimed = await callSignal({ action: 'pair_claim', code: 'abc234' }, env);
  assert.equal(claimed.status, 200);
  assert.equal(claimed.json.ok, true);
  assert.equal(claimed.json.deviceId, deviceId);

  // Second claim must fail (strictly one-time code)
  const secondClaim = await callSignal({ action: 'pair_claim', code: 'ABC234' }, env);
  assert.equal(secondClaim.status, 404);
  assert.equal(secondClaim.json.ok, false);
});

test('offer/poll_offer/answer/poll_answer round-trip preserves lanOnly flag', async () => {
  const env = { SIGNAL_KV: createMockKv() };
  const deviceId = 'b'.repeat(64);
  const sampleSdp = 'v=0\r\no=- 12345 2 IN IP4 127.0.0.1\r\ns=-\r\nm=video 9 UDP/TLS/RTP/SAVPF 102\r\n';

  const off = await callSignal({
    action: 'offer',
    deviceId,
    sessionId: 'session-123456',
    sdp: sampleSdp,
    lanOnly: true
  }, env);
  assert.equal(off.status, 200);
  assert.equal(off.json.ok, true);

  const polledOff = await callSignal({ action: 'poll_offer', deviceId }, env);
  assert.equal(polledOff.json.hasOffer, true);
  assert.equal(polledOff.json.sessionId, 'session-123456');
  assert.equal(polledOff.json.lanOnly, true);

  const ans = await callSignal({
    action: 'answer',
    deviceId,
    sessionId: 'session-123456',
    sdp: sampleSdp
  }, env);
  assert.equal(ans.status, 200);
  assert.equal(ans.json.ok, true);

  const polledAns = await callSignal({ action: 'poll_answer', deviceId, sessionId: 'session-123456' }, env);
  assert.equal(polledAns.json.hasAnswer, true);
  assert.match(polledAns.json.sdp, /m=video/);
});

test('ice_config returns STUN fallback when COTURN env vars are absent', async () => {
  const env = { SIGNAL_KV: createMockKv() };
  const res = await callSignal({ action: 'ice_config', deviceId: 'c'.repeat(64) }, env);
  assert.equal(res.status, 200);
  assert.equal(res.json.ok, true);
  assert.equal(res.json.hasTurn, false);
  assert.ok(Array.isArray(res.json.iceServers) && res.json.iceServers.length > 0);
});

test('ice_config generates valid HMAC-SHA1 ephemeral coturn credentials when configured', async () => {
  const secret = 'test-coturn-secret-123456';
  const host = 'turn.example.com';
  const env = {
    SIGNAL_KV: createMockKv(),
    COTURN_SECRET: secret,
    COTURN_HOST: host,
    COTURN_TLS_PORT: '443'
  };
  const res = await callSignal({ action: 'ice_config', deviceId: 'deadbeef'.repeat(8) }, env);
  assert.equal(res.status, 200);
  assert.equal(res.json.ok, true);
  assert.equal(res.json.hasTurn, true);

  const turnEntry = res.json.iceServers.find((s) =>
    Array.isArray(s.urls) && s.urls.some((u) => u.startsWith(`turns:${host}:443`))
  );
  assert.ok(turnEntry, 'Expected turns:<host>:443 entry');
  const expectedCred = crypto
    .createHmac('sha1', secret)
    .update(turnEntry.username)
    .digest('base64');
  assert.equal(turnEntry.credential, expectedCred);
});
