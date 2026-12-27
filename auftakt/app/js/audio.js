/* Sound: every instrument is synthesised here, no samples. */
(function (root) {
  'use strict';

  const freqOf = (midi) => 440 * Math.pow(2, (midi - 69) / 12);

  /* ---------- raw signal generators (plain Float32Arrays) ---------- */

  function noiseSource(seed) {
    let s = seed >>> 0 || 1;
    return () => {
      s ^= s << 13;
      s ^= s >>> 17;
      s ^= s << 5;
      return ((s >>> 0) / 4294967296) * 2 - 1;
    };
  }

  /* Karplus-Strong string. t60 = seconds until the note is 60 dB down, tuned with an all-pass. */
  function pluck(sr, freq, seconds, t60, bright, seed) {
    const out = new Float32Array(Math.ceil(sr * seconds));
    const period = sr / freq;
    const len = Math.max(2, Math.floor(period - 0.6));
    const frac = period - 0.5 - len;
    const c = (1 - frac) / (1 + frac);
    const gain = Math.pow(10, -3 / (t60 * freq));
    const line = new Float32Array(len);
    const noise = noiseSource(seed);
    let soft = 0;
    let mean = 0;
    for (let i = 0; i < len; i++) {
      soft += (noise() - soft) * bright;
      line[i] = soft;
      mean += soft;
    }
    mean /= len;
    for (let i = 0; i < len; i++) line[i] -= mean;
    let pos = 0;
    let prev = 0;
    let apIn = 0;
    let apOut = 0;
    for (let n = 0; n < out.length; n++) {
      const x = line[pos];
      const low = (x + prev) * 0.5;
      prev = x;
      const tuned = c * low + apIn - c * apOut;
      apIn = low;
      apOut = tuned;
      line[pos] = tuned * gain;
      out[n] = x;
      pos = pos + 1 === len ? 0 : pos + 1;
    }
    return out;
  }

  /* RBJ biquad, applied in place. */
  function biquad(data, sr, type, freq, q, db) {
    const w = (2 * Math.PI * Math.min(freq, sr * 0.45)) / sr;
    const cos = Math.cos(w);
    const alpha = Math.sin(w) / (2 * q);
    let b0, b1, b2, a0, a1, a2;
    if (type === 'lowpass') {
      b0 = (1 - cos) / 2; b1 = 1 - cos; b2 = b0; a0 = 1 + alpha; a1 = -2 * cos; a2 = 1 - alpha;
    } else if (type === 'highpass') {
      b0 = (1 + cos) / 2; b1 = -(1 + cos); b2 = b0; a0 = 1 + alpha; a1 = -2 * cos; a2 = 1 - alpha;
    } else if (type === 'bandpass') {
      b0 = alpha; b1 = 0; b2 = -alpha; a0 = 1 + alpha; a1 = -2 * cos; a2 = 1 - alpha;
    } else {
      const A = Math.pow(10, db / 40);
      b0 = 1 + alpha * A; b1 = -2 * cos; b2 = 1 - alpha * A; a0 = 1 + alpha / A; a1 = -2 * cos; a2 = 1 - alpha / A;
    }
    let x1 = 0, x2 = 0, y1 = 0, y2 = 0;
    for (let i = 0; i < data.length; i++) {
      const x = data[i];
      const y = (b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0;
      x2 = x1; x1 = x; y2 = y1; y1 = y;
      data[i] = y;
    }
    return data;
  }

  function normalize(data, peak) {
    let max = 0;
    for (let i = 0; i < data.length; i++) max = Math.max(max, Math.abs(data[i]));
    if (max > 0) for (let i = 0; i < data.length; i++) data[i] *= peak / max;
    return data;
  }

  function fadeOut(data, sr, seconds) {
    const n = Math.min(data.length, Math.floor(sr * seconds));
    for (let i = 0; i < n; i++) data[data.length - 1 - i] *= i / n;
    return data;
  }

  function mix(target, source, at, gain) {
    for (let i = 0; i < source.length && i + at < target.length; i++) target[i + at] += source[i] * gain;
  }

  /* Distorted power chord through a simple speaker cabinet. */
  function powerChord(sr, midi, seconds, muted, take) {
    const data = new Float32Array(Math.ceil(sr * seconds));
    const t60 = muted ? 0.22 : 3.2;
    const bright = muted ? 0.35 : 0.75;
    [[0, 1], [7, 0.8], [12, 0.55]].forEach(([interval, level], k) => {
      const detune = take ? 1.0016 : 0.9986;
      const s = pluck(sr, freqOf(midi + interval) * detune, seconds, t60, bright, 977 * (midi + interval) + take * 13 + 1);
      mix(data, normalize(s, 1), Math.floor(sr * 0.006 * k), level);
    });
    biquad(data, sr, 'highpass', 110, 0.7);
    normalize(data, 1);
    for (let i = 0; i < data.length; i++) data[i] = Math.tanh(data[i] * 7 + 0.15) - Math.tanh(0.15);
    biquad(data, sr, 'lowpass', 6000, 0.7);
    for (let i = 0; i < data.length; i++) data[i] = Math.tanh(data[i] * 1.8);
    biquad(data, sr, 'highpass', 90, 0.8);
    biquad(data, sr, 'peaking', 450, 1, -5);
    biquad(data, sr, 'peaking', 1900, 1.1, 4);
    biquad(data, sr, 'lowpass', 4600, 0.8);
    biquad(data, sr, 'lowpass', 5200, 0.6);
    normalize(data, 0.8);
    // A palm mute keeps dying away even though the distortion compresses the string.
    if (muted) for (let i = 0; i < data.length; i++) data[i] *= Math.exp(-i / (sr * 0.09));
    return fadeOut(data, sr, 0.03);
  }

  function leadNote(sr, midi, seconds) {
    const data = pluck(sr, freqOf(midi), seconds, 2.5, 0.8, 31 * midi + 7);
    normalize(data, 1);
    for (let i = 0; i < data.length; i++) data[i] = Math.tanh(data[i] * 5);
    biquad(data, sr, 'highpass', 250, 0.7);
    biquad(data, sr, 'peaking', 1400, 1, 5);
    biquad(data, sr, 'lowpass', 3800, 0.8);
    return fadeOut(normalize(data, 0.6), sr, 0.08);
  }

  function bassNote(sr, midi, seconds) {
    const f = freqOf(midi);
    const data = pluck(sr, f, seconds, 2.4, 0.45, 53 * midi + 3);
    normalize(data, 0.6);
    for (let i = 0; i < data.length; i++) {
      const t = i / sr;
      data[i] = Math.tanh((data[i] + 0.7 * Math.sin(2 * Math.PI * f * t) * Math.exp(-t * 2.2)) * 1.4);
    }
    biquad(data, sr, 'lowpass', 1100, 0.7);
    return fadeOut(normalize(data, 0.85), sr, 0.04);
  }

  function cleanNote(sr, midi) {
    const data = pluck(sr, freqOf(midi), 1.3, 1.5, 0.6, 71 * midi + 11);
    biquad(data, sr, 'highpass', 180, 0.7);
    biquad(data, sr, 'lowpass', 5500, 0.7);
    return fadeOut(normalize(data, 0.7), sr, 0.2);
  }

  /* A sung "ah": harmonics weighted by vowel formants, two slightly different singers. */
  function sungNote(sr, midi, seconds) {
    const data = new Float32Array(Math.ceil(sr * (seconds + 0.25)));
    const formants = [[700, 220, 1], [1100, 260, 0.45], [2500, 350, 0.18], [3400, 400, 0.06]];
    const singers = [{ cents: -6, rate: 5.1, phase: 0 }, { cents: 7, rate: 5.7, phase: 2 }];
    const f0 = freqOf(midi);
    for (const singer of singers) {
      const base = f0 * Math.pow(2, singer.cents / 1200);
      const partials = [];
      for (let k = 1; k * base < 4200 && k <= 24; k++) {
        const amp = formants.reduce((s, [f, w, g]) => s + g * Math.exp(-Math.pow((k * base - f) / w, 2)), 0.1) / Math.pow(k, 0.8);
        partials.push(amp);
      }
      let phase = singer.phase;
      for (let i = 0; i < data.length; i++) {
        const t = i / sr;
        const depth = 0.011 * Math.min(1, Math.max(0, (t - 0.35) * 2));
        phase += (2 * Math.PI * base * (1 + depth * Math.sin(2 * Math.PI * singer.rate * t + singer.phase))) / sr;
        // sin(k·x) by recurrence: one sine and cosine per sample instead of one per harmonic.
        const twice = 2 * Math.cos(phase);
        let before = 0;
        let now = Math.sin(phase);
        let v = 0;
        for (let p = 0; p < partials.length; p++) {
          v += partials[p] * now;
          const next = twice * now - before;
          before = now;
          now = next;
        }
        data[i] += v;
      }
    }
    normalize(data, 0.7);
    const attack = sr * 0.14;
    for (let i = 0; i < data.length; i++) {
      const rel = Math.min(1, Math.max(0, (data.length - i) / (sr * 0.3)));
      data[i] *= Math.min(1, i / attack) * rel;
    }
    return data;
  }

  function padNote(sr, midi, seconds) {
    const data = new Float32Array(Math.ceil(sr * (seconds + 0.6)));
    const f = freqOf(midi);
    for (let i = 0; i < data.length; i++) {
      const t = i / sr;
      const env = Math.min(1, t / 0.7) * Math.min(1, (data.length - i) / (sr * 0.6));
      data[i] = env * 0.33 * (Math.sin(2 * Math.PI * f * t) + Math.sin(2 * Math.PI * f * 1.004 * t) + 0.3 * Math.sin(2 * Math.PI * f * 2.001 * t));
    }
    return data;
  }

  const DRUMS = {
    kick(sr) {
      const d = new Float32Array(Math.ceil(sr * 0.4));
      const noise = noiseSource(5);
      let phase = 0;
      for (let i = 0; i < d.length; i++) {
        const t = i / sr;
        phase += (2 * Math.PI * (46 + 120 * Math.exp(-t * 34))) / sr;
        d[i] = Math.tanh(Math.sin(phase) * Math.exp(-t * 9) * 1.8 + (t < 0.004 ? noise() * 0.5 : 0));
      }
      return fadeOut(normalize(d, 0.95), sr, 0.02);
    },
    snare(sr) {
      const n = Math.ceil(sr * 0.3);
      const noisePart = new Float32Array(n);
      const noise = noiseSource(9);
      for (let i = 0; i < n; i++) noisePart[i] = noise() * Math.exp((-i / sr) * 17);
      biquad(noisePart, sr, 'highpass', 1500, 0.7);
      biquad(noisePart, sr, 'lowpass', 9000, 0.7);
      for (let i = 0; i < n; i++) {
        const t = i / sr;
        noisePart[i] += 0.55 * Math.exp(-t * 26) * (Math.sin(2 * Math.PI * 188 * t) + 0.6 * Math.sin(2 * Math.PI * 331 * t));
      }
      return fadeOut(normalize(noisePart, 0.8), sr, 0.02);
    },
    hat: (sr) => cymbal(sr, 0.09, 60, 7500),
    ohat: (sr) => cymbal(sr, 0.45, 9, 7000),
    crash: (sr) => cymbal(sr, 2.4, 2.1, 3200),
    click(sr) {
      const d = new Float32Array(Math.ceil(sr * 0.06));
      const noise = noiseSource(21);
      for (let i = 0; i < d.length; i++) {
        const t = i / sr;
        d[i] = Math.exp(-t * 140) * (Math.sin(2 * Math.PI * 2350 * t) + 0.5 * noise());
      }
      return normalize(d, 0.8);
    }
  };

  function cymbal(sr, seconds, decay, cut) {
    const d = new Float32Array(Math.ceil(sr * seconds));
    const noise = noiseSource(Math.round(cut));
    const partials = [3140, 4210, 5480, 6630, 8120, 9870];
    for (let i = 0; i < d.length; i++) {
      const t = i / sr;
      let metal = 0;
      for (const f of partials) metal += Math.sign(Math.sin(2 * Math.PI * f * t));
      d[i] = (noise() * 0.8 + metal * 0.08) * Math.exp(-t * decay);
    }
    biquad(d, sr, 'highpass', cut, 0.8);
    biquad(d, sr, 'lowpass', 12500, 0.7);
    return fadeOut(normalize(d, 0.6), sr, 0.02);
  }

  /* ---------- mixing desk ---------- */

  const BUSES = {
    drums: { level: 0.8, verb: 0.08 },
    bass: { level: 0.46, verb: 0 },
    guitar: { level: 0.5, verb: 0.07 },
    voice: { level: 0.46, verb: 0.4 },
    keys: { level: 1.1, verb: 0.25, echo: 0.3 },
    floor: { level: 0.09, verb: 0.4 },
    click: { level: 0.3, verb: 0.05 }
  };

  const cutoffFor = (tone) => 1500 * Math.pow(2, Math.min(1, Math.max(0, tone)) * 3.2);

  function buildDesk(ctx) {
    const master = ctx.createGain();
    const comp = ctx.createDynamicsCompressor();
    comp.threshold.value = -14;
    comp.knee.value = 8;
    comp.ratio.value = 4;
    comp.attack.value = 0.004;
    comp.release.value = 0.18;
    const out = ctx.createGain();
    out.gain.value = 0.74;
    const rumble = ctx.createBiquadFilter();
    rumble.type = 'highpass';
    rumble.frequency.value = 36;
    master.connect(rumble).connect(comp).connect(out).connect(ctx.destination);

    const reverb = ctx.createConvolver();
    const irLen = Math.floor(ctx.sampleRate * 1.8);
    const ir = ctx.createBuffer(2, irLen, ctx.sampleRate);
    for (let ch = 0; ch < 2; ch++) {
      const data = ir.getChannelData(ch);
      const noise = noiseSource(101 + ch);
      for (let i = 0; i < irLen; i++) data[i] = noise() * Math.pow(1 - i / irLen, 3.2);
    }
    reverb.buffer = ir;
    reverb.connect(master);

    const buses = {};
    for (const [name, cfg] of Object.entries(BUSES)) {
      const input = ctx.createGain();
      input.gain.value = cfg.level;
      const tone = ctx.createBiquadFilter();
      tone.type = 'lowpass';
      tone.frequency.value = cutoffFor(0.6);
      input.connect(tone).connect(master);
      if (cfg.verb) {
        const send = ctx.createGain();
        send.gain.value = cfg.verb;
        tone.connect(send).connect(reverb);
      }
      if (cfg.echo) {
        const delay = ctx.createDelay(1);
        delay.delayTime.value = 0.36;
        const feedback = ctx.createGain();
        feedback.gain.value = cfg.echo;
        tone.connect(delay).connect(feedback).connect(delay);
        feedback.connect(master);
      }
      buses[name] = { input, tone };
    }
    return { master, buses };
  }

  /* ---------- playing events ---------- */

  function createSynth(ctx, cache) {
    const sr = ctx.sampleRate;
    function buffer(key, make) {
      let b = cache.get(key);
      if (!b) {
        const data = make();
        b = ctx.createBuffer(1, data.length, sr);
        b.getChannelData(0).set(data);
        cache.set(key, b);
      }
      return b;
    }

    /* Which recordings an event needs, with their delay, level and position. */
    function voices(e, beatDur) {
      const seconds = Math.round(Math.min(3.6, e.dur * beatDur) * 20) / 20 || 0.05;
      const one = (buf, pan) => [{ buf, delay: 0, pan }];
      if (e.inst === 'drums' || e.inst === 'click') return one(buffer(e.kind, () => DRUMS[e.kind](sr)), e.kind === 'hat' ? 0.25 : 0);
      if (e.inst === 'bass') return one(buffer(`b${e.midi}:${seconds}`, () => bassNote(sr, e.midi, seconds + 0.05)), 0);
      if (e.inst === 'guitar' && e.kind === 'lead') return one(buffer(`l${e.midi}:${seconds}`, () => leadNote(sr, e.midi, seconds)), 0.1);
      if (e.inst === 'guitar') {
        const muted = e.kind === 'mute';
        const len = muted ? 0.24 : Math.min(2.6, seconds + 0.08);
        // Two takes, panned apart, like a doubled rhythm track.
        return [0, 1].map((take) => ({
          buf: buffer(`g${e.midi}:${muted}:${len.toFixed(2)}:${take}`, () => powerChord(sr, e.midi, len, muted, take)),
          delay: take * 0.011,
          pan: take ? 0.6 : -0.6
        }));
      }
      if (e.inst === 'voice') return one(buffer(`v${e.midi}:${seconds}`, () => sungNote(sr, e.midi, seconds)), 0);
      if (e.inst === 'keys') return one(buffer(`k${e.midi}`, () => cleanNote(sr, e.midi)), (e.midi % 2 ? 1 : -1) * 0.3);
      return one(buffer(`f${e.midi}:${seconds}`, () => padNote(sr, e.midi, seconds)), 0);
    }

    function play(desk, e, when, beatDur) {
      for (const v of voices(e, beatDur)) {
        const src = ctx.createBufferSource();
        src.buffer = v.buf;
        const g = ctx.createGain();
        g.gain.value = e.vel;
        let node = src.connect(g);
        if (v.pan && ctx.createStereoPanner) {
          const p = ctx.createStereoPanner();
          p.pan.value = v.pan;
          node = node.connect(p);
        }
        node.connect(desk.buses[e.inst].input);
        src.start(Math.max(0, when + v.delay));
      }
    }

    play.prepare = voices;
    return play;
  }

  function createEngine() {
    let ctx = null;
    let synth = null;
    let desk = null;
    let timer = null;
    let playing = null;
    let muted = false;
    const cache = new Map();
    const clock = () => (ctx ? ctx.currentTime : performance.now() / 1000);

    /* Must run inside a tap: browsers only allow sound after one. */
    function unlock() {
      const AC = root.AudioContext || root.webkitAudioContext;
      if (!AC) return false;
      try {
        if (!ctx) {
          ctx = new AC({ latencyHint: 'interactive' });
          synth = createSynth(ctx, cache);
        }
        if (ctx.state === 'suspended') ctx.resume().catch(() => {});
        return true;
      } catch (err) {
        ctx = null;
        return false;
      }
    }

    function halt(fade) {
      clearInterval(timer);
      timer = null;
      playing = null;
      if (desk && ctx) {
        const old = desk;
        const t = ctx.currentTime;
        old.master.gain.setValueAtTime(old.master.gain.value, t);
        old.master.gain.linearRampToValueAtTime(0, t + fade);
        setTimeout(() => old.master.disconnect(), (fade + 0.1) * 1000);
        desk = null;
      }
    }

    function freshDesk() {
      if (!ctx) return null;
      const d = buildDesk(ctx);
      d.master.gain.value = muted ? 0 : 1;
      return d;
    }

    function pump() {
      const p = playing;
      if (!p) return;
      const ahead = root.document && root.document.hidden ? 2 : 0.5;
      const now = clock();
      // After the page slept, carry on from now instead of replaying the gap.
      if (p.next < now - 0.5) p.next = now + 0.05;
      while (p.next < now + ahead) {
        const bar = p.barAt(p.index);
        if (!bar) {
          if (p.next <= now) {
            const done = p.onEnd;
            halt(0.4);
            if (done) done();
          }
          return;
        }
        const beatDur = 60 / bar.bpm;
        if (desk) {
          for (const [name, layer] of Object.entries(bar.layers || {})) {
            desk.buses[name].tone.frequency.setValueAtTime(cutoffFor(layer.tone), p.next);
          }
          for (const e of bar.events) synth(desk, e, p.next + e.beat * beatDur, beatDur);
        }
        p.bars.push({ index: p.index, time: p.next, beatDur, bar });
        if (p.bars.length > 6) p.bars.shift();
        p.next += beatDur * 4;
        p.index++;
      }
    }

    return {
      unlock,
      setMuted(value) {
        muted = value;
        if (desk && ctx) desk.master.gain.setTargetAtTime(value ? 0 : 1, ctx.currentTime, 0.03);
      },

      /* barAt(index) returns { bpm, events, layers } or null when the piece is over. */
      play(barAt, opts) {
        halt(0.05);
        desk = freshDesk();
        playing = { barAt, index: 0, next: clock() + ((opts && opts.delay) || 0.06), bars: [], onEnd: opts && opts.onEnd };
        pump();
        timer = setInterval(pump, 40);
      },

      /* Four stick clicks. Returns the seconds from now to each beat and to the downbeat after. */
      countIn(bpm) {
        if (playing) halt(0.05);
        if (!desk) desk = freshDesk();
        const beat = 60 / bpm;
        const lead = 0.12;
        if (desk && ctx) {
          for (let i = 0; i < 4; i++) synth(desk, { inst: 'click', kind: 'click', vel: i ? 0.9 : 1, dur: 0.25 }, ctx.currentTime + lead + i * beat, beat);
        }
        return { beats: [0, 1, 2, 3].map((i) => lead + i * beat), downbeat: lead + 4 * beat };
      },

      /* Where playback is now: { index, beat, bar } or null. */
      position() {
        if (!playing) return null;
        const now = clock() - ((ctx && ctx.outputLatency) || 0);
        for (let i = playing.bars.length - 1; i >= 0; i--) {
          const b = playing.bars[i];
          if (b.time <= now) return { index: b.index, beat: Math.min(4, (now - b.time) / b.beatDur), bar: b.bar };
        }
        return null;
      },

      isPlaying: () => !!playing,

      /* Computes the recordings of some bars ahead of time, a few per turn so the page stays responsive. */
      prepare(barAt, bars) {
        if (!ctx) return;
        const queue = [];
        for (let i = 0; i < bars; i++) {
          const bar = barAt(i);
          if (bar) for (const e of bar.events) queue.push([e, 60 / bar.bpm]);
        }
        const step = () => {
          const until = performance.now() + 12;
          while (queue.length && performance.now() < until) synth.prepare(...queue.shift());
          if (queue.length) setTimeout(step, 8);
        };
        step();
      },

      stop(fade) {
        halt(fade === undefined ? 0.15 : fade);
      },

      /* A proper ending instead of a cut: last chord and cymbal. */
      ending(root_) {
        halt(0.12);
        desk = freshDesk();
        if (!desk) return;
        const t = ctx.currentTime + 0.12;
        synth(desk, { inst: 'guitar', kind: 'chord', midi: root_, dur: 4, vel: 0.9 }, t, 0.6);
        synth(desk, { inst: 'drums', kind: 'kick', vel: 1, dur: 1 }, t, 0.6);
        synth(desk, { inst: 'drums', kind: 'crash', vel: 0.8, dur: 4 }, t, 0.6);
      },

      pluck(midi) {
        if (!unlock() || muted) return;
        const d = desk || (desk = freshDesk());
        synth(d, { inst: 'keys', kind: 'note', midi, dur: 1, vel: 0.9 }, ctx.currentTime + 0.01, 0.6);
      }
    };
  }

  /* Renders bars offline with the same instruments, for the MP3 export. */
  async function render(barAt, sampleRate) {
    const bars = [];
    for (let i = 0, b = barAt(0); b; b = barAt(++i)) bars.push(b);
    const total = bars.reduce((s, b) => s + (240 / b.bpm), 0) + 2.2;
    const OAC = root.OfflineAudioContext || root.webkitOfflineAudioContext;
    const ctx = new OAC(2, Math.ceil(total * sampleRate), sampleRate);
    const synth = createSynth(ctx, new Map());
    const desk = buildDesk(ctx);
    let t = 0.05;
    for (const bar of bars) {
      const beatDur = 60 / bar.bpm;
      for (const [name, layer] of Object.entries(bar.layers || {})) desk.buses[name].tone.frequency.setValueAtTime(cutoffFor(layer.tone), t);
      for (const e of bar.events) synth(desk, e, t + e.beat * beatDur, beatDur);
      t += beatDur * 4;
    }
    return ctx.startRendering();
  }

  async function toMp3(audio) {
    const left = audio.getChannelData(0);
    const right = audio.getChannelData(1);
    let peak = 0;
    for (let i = 0; i < left.length; i++) peak = Math.max(peak, Math.abs(left[i]), Math.abs(right[i]));
    const gain = peak > 0 ? 0.89 / peak : 1;
    const encoder = new root.lamejs.Mp3Encoder(2, audio.sampleRate, 160);
    const parts = [];
    const block = 1152;
    const l = new Int16Array(block);
    const r = new Int16Array(block);
    for (let at = 0, n = 0; at < left.length; at += block, n++) {
      const size = Math.min(block, left.length - at);
      for (let i = 0; i < size; i++) {
        l[i] = left[at + i] * gain * 32767;
        r[i] = right[at + i] * gain * 32767;
      }
      const chunk = encoder.encodeBuffer(l.subarray(0, size), r.subarray(0, size));
      if (chunk.length) parts.push(new Uint8Array(chunk));
      if (n % 150 === 149) await new Promise((done) => setTimeout(done, 0));
    }
    const tail = encoder.flush();
    if (tail.length) parts.push(new Uint8Array(tail));
    return new Blob(parts, { type: 'audio/mpeg' });
  }

  root.AuftaktAudio = { createEngine, render, toMp3, generators: { pluck, powerChord, bassNote, sungNote, DRUMS }, freqOf };
})(typeof window !== 'undefined' ? window : globalThis);
