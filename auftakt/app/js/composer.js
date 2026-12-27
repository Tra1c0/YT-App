/* Turns a day into music: same day, same energy, same entries give the same notes.
   The audio engine plays these events and the record draws them, so both always agree. */
(function (root) {
  'use strict';

  const Core = typeof module !== 'undefined' && module.exports ? require('./core.js') : root.AuftaktCore;

  const LOW_E = 40; // MIDI note of the open low E string
  const TEMPO = [68, 80, 96, 112];
  const LOOP_BARS = 4;

  // Chord roots in semitones above E.
  const PROGRESSIONS = [
    [0, 0, 8, 10], // Em C D
    [0, 3, 10, 0], // Em G D
    [0, 1, 0, 10], // phrygian: Em F D
    [0, 8, 3, 10], // Em C G D
    [0, 0, 5, 7], // Em Am Bm
    [0, 10, 8, 7] // Andalusian: Em D C B
  ];
  const MINOR_ROOTS = new Set([0, 5]);

  // 16 steps per bar: X let ring, m palm mute, - hold, . rest
  const RIFFS = [
    'X-mmX-mmX-mmX-X-',
    'X---mm.mX---mm.m',
    'mmX.mmX.mmX.X-X-',
    'X-------mmmmX---',
    'X--X--X-mm.mm.mm',
    'X-mm.mX-mm.mX-mm'
  ];

  const GROOVES = {
    half: { kick: 'x.....x...x.....', snare: '........x.......', hat: 'x.x.x.x.x.x.x.x.' },
    rock: { kick: 'x.......x.x.....', snare: '....x.......x...', hat: 'x.x.x.x.x.x.x.x.' },
    drive: { kick: 'x.x...x.x.x...x.', snare: '....x.......x...', hat: 'x.x.x.x.x.x.x.x.' },
    double: { kick: 'x.x.x.x.x.x.x.x.', snare: '....x.......x...', hat: 'x...x...x...x...' }
  };
  const GROOVES_BY_ENERGY = [['half'], ['half', 'rock'], ['rock', 'drive'], ['drive', 'double']];

  const INSTRUMENTS = ['drums', 'bass', 'guitar', 'voice', 'keys'];
  const UNRATED_TONE = 0.6;

  function buildSong(day, energy) {
    const e = Math.min(3, Math.max(0, Math.round(energy)));
    const r = Core.rng(Core.hash('song|' + day));
    const pick = (arr) => arr[Math.floor(r() * arr.length)];
    const progression = pick(PROGRESSIONS);
    const riff = pick(RIFFS);
    const groove = pick(GROOVES_BY_ENERGY[e]);
    const bpm = TEMPO[e] + Math.floor(r() * 7) - 3;
    const roots = progression.map((offset) => LOW_E + offset);
    const chords = progression.map((offset) => {
      const root = LOW_E + offset;
      const third = MINOR_ROOTS.has(offset) ? 3 : 4;
      return [root, root + third, root + 7];
    });
    // Sung line: one chord tone per bar, always the closest to the note before.
    let last = 67;
    const melody = chords.map((chord) => {
      const options = [];
      for (const tone of chord) {
        for (let n = tone + 12; n <= 76; n += 12) if (n >= 60 && n !== last) options.push(n);
      }
      options.sort((a, b) => Math.abs(a - last) - Math.abs(b - last) || a - b);
      last = options[r() < 0.7 ? 0 : 1] || options[0];
      return last;
    });
    return { day, energy: e, bpm, progression, roots, chords, riff, groove, melody };
  }

  const STEP = 0.25; // one sixteenth in beats

  function steps(pattern, fn) {
    for (let i = 0; i < pattern.length; i++) if (pattern[i] !== '.' && pattern[i] !== '-') fn(i, pattern[i]);
  }

  /* Length of a ringing note: up to the next step that is not a hold. */
  function holdLength(pattern, i) {
    let j = i + 1;
    while (j < pattern.length && pattern[j] === '-') j++;
    return (j - i) * STEP;
  }

  const ev = (inst, kind, beat, dur, midi, vel, variant) => ({ inst, kind, beat, dur, midi, vel, variant });

  function drums(song, bar, two, out) {
    const g = GROOVES[song.groove];
    steps(g.kick, (i) => out.push(ev('drums', 'kick', i * STEP, STEP, 36, 1, 0)));
    steps(g.snare, (i) => out.push(ev('drums', 'snare', i * STEP, STEP, 38, 0.9, 0)));
    steps(g.hat, (i) => out.push(ev('drums', 'hat', i * STEP, STEP, 42, i % 4 ? 0.45 : 0.7, 0)));
    if (two) {
      for (const i of [7, 9, 15]) out.push(ev('drums', 'snare', i * STEP, STEP, 38, 0.3, 1));
      out.push(ev('drums', 'ohat', 14 * STEP, 2 * STEP, 46, 0.6, 1));
    }
    if (bar % 8 === 0) out.push(ev('drums', 'crash', 0, 4, 49, 0.7, 0));
    if (bar % 8 === 7) {
      for (const i of [12, 13, 14, 15]) out.push(ev('drums', 'snare', i * STEP, STEP, 38, 0.4 + (i - 12) * 0.18, 0));
    }
  }

  function bass(song, bar, two, out) {
    const root = song.roots[bar % LOOP_BARS];
    const note = root - 12 < 28 ? root : root - 12;
    const hits = [];
    steps(GROOVES[song.groove === 'double' ? 'drive' : song.groove].kick, (i) => hits.push(i));
    hits.forEach((i, k) => {
      const next = k + 1 < hits.length ? hits[k + 1] : 16;
      out.push(ev('bass', 'note', i * STEP, (next - i) * STEP, note, i === 0 ? 1 : 0.8, 0));
    });
    if (two) for (const i of [7, 14]) out.push(ev('bass', 'note', i * STEP, STEP, note + 12, 0.55, 1));
  }

  function guitar(song, bar, two, out) {
    const root = song.roots[bar % LOOP_BARS];
    steps(song.riff, (i, c) => {
      if (c === 'm') out.push(ev('guitar', 'mute', i * STEP, STEP, root, i % 4 ? 0.7 : 0.9, 0));
      else out.push(ev('guitar', 'chord', i * STEP, holdLength(song.riff, i), root, 0.9, 0));
    });
    if (two) {
      const chord = song.chords[bar % LOOP_BARS];
      [2, 1, 0, 1].forEach((k, q) => out.push(ev('guitar', 'lead', q, 0.9, chord[k] + 24, 0.45, 1)));
    }
  }

  function voice(song, bar, two, out) {
    const note = song.melody[bar % LOOP_BARS];
    out.push(ev('voice', 'note', 0, 3.6, note, 0.8, 0));
    if (two) {
      const chord = song.chords[bar % LOOP_BARS].map((n) => ((n % 12) + 12) % 12);
      let high = note + 1;
      while (!chord.includes(high % 12)) high++;
      out.push(ev('voice', 'note', 1, 2.6, high, 0.5, 1));
    }
  }

  function keys(song, bar, two, out) {
    const [a, b, c] = song.chords[bar % LOOP_BARS].map((n) => n + 24);
    const tones = [a, b, c, a + 12];
    [0, 2, 1, 2, 3, 2, 1, 2].forEach((t, i) => out.push(ev('keys', 'note', i / 2, 0.5, tones[t], i ? 0.55 : 0.75, 0)));
    if (two) [1, 5, 9, 13].forEach((i, k) => out.push(ev('keys', 'note', i * STEP, STEP, tones[(k + 2) % 4] + 12, 0.3, 1)));
  }

  const PARTS = { drums, bass, guitar, voice, keys };

  /* layers: { inst: { count, tone } }. Extras add the pulse ('click') and a soft held chord ('floor'). */
  function barEvents(song, bar, layers, extras) {
    const out = [];
    for (const inst of INSTRUMENTS) {
      if (layers[inst]) PARTS[inst](song, bar, layers[inst].count > 1, out);
    }
    if (extras && extras.click && !layers.drums) {
      for (let q = 0; q < 4; q++) out.push(ev('click', 'click', q, STEP, 76, q ? 0.35 : 0.6, 0));
    }
    if (extras && extras.floor) {
      for (const n of song.chords[bar % LOOP_BARS]) out.push(ev('floor', 'pad', 0, 4, n + 12, 0.6, 0));
    }
    return out.sort((a, b) => a.beat - b.beat);
  }

  function layersFromEntries(entries) {
    const layers = {};
    for (const e of entries) {
      const inst = Core.CATS[e.cat].inst;
      const l = layers[inst] || (layers[inst] = { count: 0, rated: 0, sum: 0, tone: UNRATED_TONE });
      l.count++;
      if (e.actual !== null && e.actual !== undefined) {
        l.rated++;
        l.sum += e.actual;
        l.tone = l.sum / l.rated / 10;
      }
    }
    return layers;
  }

  /* Live session: the longer someone keeps going, the more of the band joins. */
  function arrangement(bar, currentInst, earned) {
    const layers = {};
    const add = (inst, count) => {
      const before = layers[inst] ? layers[inst].count : 0;
      layers[inst] = { count: before + count, tone: earned[inst] ? earned[inst].tone : UNRATED_TONE };
    };
    const others = INSTRUMENTS.filter((i) => i !== currentInst && earned[i]);
    add(currentInst, 1);
    others.forEach((inst, k) => {
      if (bar >= 8 || (bar >= 4 && k === 0)) add(inst, Math.min(2, earned[inst].count));
    });
    if (bar >= 16 || (earned[currentInst] && bar >= 8)) add(currentInst, 1);
    return { layers, extras: { click: true, floor: bar >= 2 } };
  }

  /* One ring per entry: the notes that entry adds to the loop. angle and length are 0..1 of one loop. */
  function recordBands(song, entries) {
    const seen = {};
    return entries.map((entry) => {
      const cat = Core.CATS[entry.cat];
      const ordinal = seen[entry.cat] || 0;
      seen[entry.cat] = ordinal + 1;
      const notes = [];
      for (let bar = 0; bar < LOOP_BARS; bar++) {
        for (const e of barEvents(song, bar, { [cat.inst]: { count: 2 } }, null)) {
          if (e.variant !== Math.min(1, ordinal) || e.kind === 'crash') continue;
          notes.push({
            at: (bar * 4 + e.beat) / (LOOP_BARS * 4),
            len: e.dur / (LOOP_BARS * 4),
            height: noteHeight(e),
            vel: e.vel,
            kind: e.kind
          });
        }
      }
      return { id: entry.id, ink: cat.ink, notes, strength: entry.actual === null ? UNRATED_TONE : entry.actual / 10 };
    });
  }

  const DRUM_HEIGHT = { kick: 0.15, snare: 0.5, hat: 0.85, ohat: 0.95 };
  const RANGE = { bass: [28, 63], guitar: [40, 80], voice: [60, 84], keys: [64, 100] };

  function noteHeight(e) {
    if (e.inst === 'drums') return DRUM_HEIGHT[e.kind] || 0.5;
    const [lo, hi] = RANGE[e.inst];
    return Math.min(1, Math.max(0, (e.midi - lo) / (hi - lo)));
  }

  /* Guitar tablature of the day's riff, one block per bar; repeated bars are folded.
     Roots from A upwards move to the A string, so every fret stays a single digit. */
  function tabFor(song) {
    const blocks = [];
    for (let bar = 0; bar < LOOP_BARS; bar++) {
      const offset = song.roots[bar] - LOW_E;
      const onA = offset >= 5;
      const fret = onA ? offset - 5 : offset;
      const shape = onA ? ['A', 'D', 'G'] : ['E', 'A', 'D'];
      const lines = { pm: '   ', G: 'G |', D: 'D |', A: 'A |', E: 'E |' };
      for (let i = 0; i < 16; i++) {
        const c = song.riff[i];
        const played = {};
        if (c === 'X' || c === 'm') {
          played[shape[0]] = fret;
          played[shape[1]] = fret + 2;
          if (c === 'X') played[shape[2]] = fret + 2;
        }
        for (const string of ['G', 'D', 'A', 'E']) lines[string] += string in played ? `${played[string]}-` : '--';
        lines.pm += c === 'm' ? 'PM' : '  ';
      }
      const text = [lines.pm.trimEnd(), lines.G + '|', lines.D + '|', lines.A + '|', lines.E + '|'].join('\n');
      const prev = blocks[blocks.length - 1];
      if (prev && prev.text === text) prev.times++;
      else blocks.push({ text, times: 1 });
    }
    return blocks;
  }

  const api = { LOW_E, TEMPO, LOOP_BARS, INSTRUMENTS, UNRATED_TONE, buildSong, barEvents, layersFromEntries, arrangement, recordBands, noteHeight, tabFor };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.AuftaktComposer = api;
})(typeof window !== 'undefined' ? window : globalThis);
