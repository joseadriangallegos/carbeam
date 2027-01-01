// CarBeam Real-Time Ring Buffer AudioWorkletProcessor
// Runs on the browser's dedicated audio thread for glitch-free continuous playback
// with built-in linear resampling, gentle adaptive clock-drift compensation,
// and switchable Adaptive (60ms->130ms) vs. Stable (110ms) prebuffering.

class CarBeamAudioProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.capacity = 32768; // ~680 ms at 48 kHz
    this.mask = this.capacity - 1;
    this.bufL = new Float32Array(this.capacity);
    this.bufR = new Float32Array(this.capacity);
    this.writePos = 0;
    this.readPos = 0; // fractional index into ring buffer
    this.available = 0;
    this.srcRate = sampleRate;
    this.playing = false;
    this.lastL = 0;
    this.lastR = 0;

    // Buffer strategy: adaptive starts snappy at 60ms and steps up on underrun;
    // stable holds a fixed 110ms cushion.
    this.adaptive = false;
    this.targetPrebufferSec = 0.11;
    this.cleanFramesSinceUnderrun = 0;

    this.port.onmessage = (ev) => {
      const msg = ev.data;
      if (!msg) return;
      if (msg.type === 'config') {
        this.adaptive = Boolean(msg.adaptive);
        this.targetPrebufferSec = this.adaptive ? 0.06 : 0.11;
        this.cleanFramesSinceUnderrun = 0;
        return;
      }
      if (msg.type === 'reset') {
        this.writePos = 0;
        this.readPos = 0;
        this.available = 0;
        this.playing = false;
        this.lastL = 0;
        this.lastR = 0;
        this.targetPrebufferSec = this.adaptive ? 0.06 : 0.11;
        this.cleanFramesSinceUnderrun = 0;
        return;
      }
      const left = msg.left;
      const right = msg.right || left;
      const rate = msg.rate || 48000;
      if (!left || left.length === 0) return;

      if (rate !== this.srcRate) {
        this.srcRate = rate;
      }

      const n = left.length;
      const maxFillSec = this.adaptive ? Math.max(0.20, this.targetPrebufferSec + 0.14) : 0.32;
      const trimTargetSec = this.adaptive ? this.targetPrebufferSec + 0.02 : 0.12;
      const maxFill = Math.floor(this.srcRate * maxFillSec);
      if (this.available + n > maxFill) {
        const drop = (this.available + n) - Math.floor(this.srcRate * trimTargetSec);
        this.readPos = (this.readPos + drop) % this.capacity;
        this.available = Math.max(0, this.available - drop);
      }

      let w = this.writePos;
      for (let i = 0; i < n; i++) {
        this.bufL[w] = left[i];
        this.bufR[w] = right[i];
        w = (w + 1) & this.mask;
      }
      this.writePos = w;
      this.available = Math.min(this.capacity - 1, this.available + n);
    };
  }

  process(inputs, outputs) {
    const out = outputs[0];
    if (!out || out.length === 0) return true;
    const outL = out[0];
    const outR = out.length > 1 ? out[1] : null;
    const frames = outL.length;

    const prebufferSec = this.adaptive ? this.targetPrebufferSec : 0.11;
    const prebuffer = Math.floor(this.srcRate * prebufferSec);
    if (!this.playing) {
      if (this.available >= prebuffer) {
        this.playing = true;
      } else {
        outL.fill(0);
        if (outR) outR.fill(0);
        return true;
      }
    }

    // Adaptive resampling ratio to absorb crystal clock drift silently
    let ratio = this.srcRate / sampleRate;
    const fillSec = this.available / this.srcRate;
    const highWater = this.adaptive ? prebufferSec + 0.075 : 0.20;
    const lowWater = this.adaptive ? Math.max(0.025, prebufferSec - 0.03) : 0.045;
    if (fillSec > highWater) {
      ratio *= 1.004;
    } else if (fillSec < lowWater) {
      ratio *= 0.996;
    }

    let hadUnderrun = false;
    for (let i = 0; i < frames; i++) {
      if (this.available < 2) {
        // Underrun: gently decay last sample to 0 (no click) and re-prebuffer
        this.lastL *= 0.92;
        this.lastR *= 0.92;
        outL[i] = this.lastL;
        if (outR) outR[i] = this.lastR;
        this.playing = false;
        hadUnderrun = true;
        continue;
      }

      const idx0 = Math.floor(this.readPos) & this.mask;
      const idx1 = (idx0 + 1) & this.mask;
      const frac = this.readPos - Math.floor(this.readPos);

      const sL = this.bufL[idx0] + (this.bufL[idx1] - this.bufL[idx0]) * frac;
      const sR = this.bufR[idx0] + (this.bufR[idx1] - this.bufR[idx0]) * frac;
      outL[i] = sL;
      if (outR) outR[i] = sR;
      this.lastL = sL;
      this.lastR = sR;

      const prevInt = Math.floor(this.readPos);
      this.readPos += ratio;
      const advanced = Math.floor(this.readPos) - prevInt;
      if (advanced > 0) {
        this.available = Math.max(0, this.available - advanced);
      }
      if (this.readPos >= this.capacity) {
        this.readPos -= this.capacity;
      }
    }

    if (this.adaptive) {
      if (hadUnderrun) {
        this.targetPrebufferSec = Math.min(0.13, this.targetPrebufferSec + 0.02);
        this.cleanFramesSinceUnderrun = 0;
      } else {
        this.cleanFramesSinceUnderrun += frames;
        // Gently recover back down toward 60ms after 8s of clean playback
        if (this.targetPrebufferSec > 0.06 && this.cleanFramesSinceUnderrun >= sampleRate * 8) {
          this.targetPrebufferSec = Math.max(0.06, this.targetPrebufferSec - 0.01);
          this.cleanFramesSinceUnderrun = 0;
        }
      }
    }

    return true;
  }
}

registerProcessor('carbeam-audio-processor', CarBeamAudioProcessor);
