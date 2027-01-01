import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const repoRoot = path.resolve(import.meta.dirname, '..');
const webDir = path.join(repoRoot, 'web-client');

function loadAudioWorkletProcessor(contextSampleRate = 48000) {
  let RegisteredClass = null;
  class MockAudioWorkletProcessor {
    constructor() {
      this.port = { onmessage: null };
    }
  }
  const code = fs.readFileSync(path.join(webDir, 'audio-worklet.js'), 'utf8');
  const sandbox = {
    AudioWorkletProcessor: MockAudioWorkletProcessor,
    sampleRate: contextSampleRate,
    Float32Array,
    Math,
    registerProcessor: (_name, cls) => {
      RegisteredClass = cls;
    }
  };
  vm.runInNewContext(code, sandbox);
  assert.ok(RegisteredClass, 'CarBeamAudioProcessor must register');
  return new RegisteredClass();
}

test('AudioWorklet prebuffers 110ms then outputs continuous resampled audio', () => {
  const proc = loadAudioWorkletProcessor(48000);
  const outL = new Float32Array(128);
  const outR = new Float32Array(128);

  // Before prebuffer threshold (110ms = 5280 frames at 48kHz), output stays silent
  proc.port.onmessage({ data: { left: new Float32Array(960).fill(0.5), rate: 48000 } });
  proc.process([], [[outL, outR]]);
  assert.equal(outL[0], 0);

  // Feed 6 more 20ms chunks (total 140ms > 110ms prebuffer)
  for (let i = 0; i < 6; i++) {
    proc.port.onmessage({ data: { left: new Float32Array(960).fill(0.4), right: new Float32Array(960).fill(-0.4), rate: 48000 } });
  }
  proc.process([], [[outL, outR]]);
  assert.ok(outL[64] > 0.3, `Expected audible left channel, got ${outL[64]}`);
  assert.ok(outR[64] < -0.3 || outR[64] > 0.3, 'Expected active right channel');
});

test('AudioWorklet handles 24kHz -> 48kHz resampling and reset cleanly', () => {
  const proc = loadAudioWorkletProcessor(48000);
  for (let i = 0; i < 8; i++) {
    proc.port.onmessage({ data: { left: new Float32Array(480).fill(0.25), rate: 24000 } });
  }
  const outL = new Float32Array(128);
  const outR = new Float32Array(128);
  proc.process([], [[outL, outR]]);
  assert.ok(Math.abs(outL[10] - 0.25) < 0.01);

  proc.port.onmessage({ data: { type: 'reset' } });
  proc.process([], [[outL, outR]]);
  assert.equal(outL[0], 0);
});

test('AudioWorklet adaptive mode starts playback at 60ms and steps up after underrun', () => {
  const proc = loadAudioWorkletProcessor(48000);
  proc.port.onmessage({ data: { type: 'config', adaptive: true } });

  const outL = new Float32Array(128);
  const outR = new Float32Array(128);

  // Feed 3 x 20ms = 60ms (2880 frames) -> should start playing immediately in adaptive mode
  for (let i = 0; i < 3; i++) {
    proc.port.onmessage({ data: { left: new Float32Array(960).fill(0.5), rate: 48000 } });
  }
  proc.process([], [[outL, outR]]);
  assert.ok(outL[10] > 0.4, `Expected audio in adaptive 60ms mode, got ${outL[10]}`);

  // Drain buffer to trigger an underrun -> targetPrebufferSec should step up from 0.06 to 0.08
  for (let i = 0; i < 30; i++) {
    proc.process([], [[outL, outR]]);
  }
  assert.ok(proc.targetPrebufferSec >= 0.08, `Expected adaptive step-up, got ${proc.targetPrebufferSec}`);
});

test('PWA manifest, service worker, headers, and PNG icons are valid and present', () => {
  const manifestPath = path.join(webDir, 'manifest.webmanifest');
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));

  assert.equal(manifest.name, 'CarBeam');
  assert.equal(manifest.display, 'standalone');
  assert.ok(Array.isArray(manifest.icons) && manifest.icons.length >= 3);

  for (const icon of manifest.icons) {
    const cleanSrc = icon.src.split('?')[0].replace(/^\//, '');
    const fullPath = path.join(webDir, cleanSrc);
    assert.ok(fs.existsSync(fullPath), `Missing manifest icon: ${cleanSrc}`);
    const stat = fs.statSync(fullPath);
    assert.ok(stat.size > 1000, `Icon too small: ${cleanSrc}`);
  }

  assert.ok(fs.existsSync(path.join(webDir, 'apple-touch-icon.png')));
  assert.ok(fs.existsSync(path.join(webDir, 'sw.js')));
  const headers = fs.readFileSync(path.join(webDir, '_headers'), 'utf8');
  assert.match(headers, /\/sw\.js/);
  assert.match(headers, /no-cache/);
});

test('i18n dictionary provides all 9 locales with complete key parity and Apps tab label', () => {
  const code = fs.readFileSync(path.join(webDir, 'i18n.js'), 'utf8');
  const loadForLang = (langTag) => {
    const mockWin = { navigator: { language: langTag, languages: [langTag] } };
    const mockDoc = {
      documentElement: { lang: 'en' },
      querySelectorAll: () => []
    };
    const sandbox = { window: mockWin, navigator: mockWin.navigator, document: mockDoc };
    vm.runInNewContext(code, sandbox);
    return mockWin.CarBeamI18n;
  };

  const i18n = loadForLang('en-US');
  assert.ok(i18n, 'window.CarBeamI18n must be exposed');

  const expectedLocales = ['en', 'es', 'fr', 'de', 'it', 'pt', 'nl', 'no', 'zh'];
  const enKeys = Object.keys(i18n.DICTS.en);
  assert.ok(enKeys.length >= 20, 'Expected comprehensive i18n key set');

  for (const loc of expectedLocales) {
    const dict = i18n.DICTS[loc];
    assert.ok(dict, `Missing dictionary for ${loc}`);
    for (const key of enKeys) {
      assert.equal(typeof dict[key], 'string', `Missing key "${key}" in locale "${loc}"`);
      assert.ok(dict[key].trim().length > 0, `Empty value for "${key}" in locale "${loc}"`);
    }
    assert.equal(dict.btn_apps, '⊞ Apps', `Expected btn_apps="⊞ Apps" in locale "${loc}"`);
  }

  // Verify locale auto-detection & fallback
  assert.equal(loadForLang('nb-NO').lang, 'no');
  assert.equal(loadForLang('es-ES').lang, 'es');
  assert.equal(loadForLang('zh-CN').lang, 'zh');
  assert.equal(loadForLang('ja-JP').lang, 'en');

  // Verify live setLang override and reset to auto
  const live = loadForLang('es-ES');
  assert.equal(live.setLang('de'), 'de');
  assert.equal(live.lang, 'de');
  assert.equal(live.t('btn_settings'), '⚙ Einstellungen');
  assert.equal(live.setLang(''), 'es');
  assert.equal(live.lang, 'es');
});
