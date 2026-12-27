'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Core = require('../app/js/core.js');
const Composer = require('../app/js/composer.js');

const at = (y, m, d, h = 12, min = 0) => new Date(y, m - 1, d, h, min).getTime();
const NOW = at(2026, 12, 27, 15);

function logged(state, actId, when, predicted, actual, energy = 1) {
  const act = state.activities.find((a) => a.id === actId);
  Core.startSession(state, act, { predicted, energy }, when);
  Core.endSession(state, true, when + 5 * 60000);
  return Core.logSession(state, actual, when + 6 * 60000);
}

test('a day ends at four in the morning', () => {
  assert.equal(Core.dayKey(at(2026, 12, 28, 3, 59)), '2026-12-27');
  assert.equal(Core.dayKey(at(2026, 12, 28, 4, 0)), '2026-12-28');
  assert.equal(Core.dayKey(at(2027, 1, 1, 1)), '2026-12-31');
});

test('proposals never ask for more energy than there is', () => {
  const state = Core.createState();
  for (let energy = 0; energy < 4; energy++) {
    const ranked = Core.rank(state, NOW, energy);
    assert.ok(ranked.length > 0);
    assert.ok(ranked.every((r) => r.act.energy <= energy && r.reason), `energy ${energy}`);
  }
});

test('something already done today moves down, switched-off items are never proposed', () => {
  const state = Core.createState();
  const first = Core.rank(state, NOW, 1)[0].act;
  logged(state, first.id, NOW - 3600000, null, null);
  assert.notEqual(Core.rank(state, NOW, 1)[0].act.id, first.id);
  state.activities.forEach((a) => (a.on = a.id === 'wasser'));
  assert.deepEqual(Core.rank(state, NOW, 3).map((r) => r.act.id), ['wasser']);
});

test('the small version is what gets logged, with at most two minutes planned', () => {
  const state = Core.createState();
  const act = state.activities.find((a) => a.id === 'duschen');
  Core.startSession(state, act, { small: true, predicted: 3 }, NOW);
  assert.equal(state.active.name, 'Nur das Wasser anstellen');
  assert.equal(state.active.minutes, 2);
  Core.endSession(state, false, NOW + 30000);
  const entry = Core.logSession(state, 6, NOW + 40000);
  assert.equal(entry.finished, false);
  assert.equal(entry.seconds, 30);
  assert.equal(entry.predicted, 3);
  assert.equal(entry.actual, 6);
  assert.equal(state.active, null);
});

test('sanitize keeps a real state, rejects foreign files and drops broken rows', () => {
  const state = Core.createState();
  logged(state, 'wasser', NOW, 2, 7);
  state.anchors.push({ id: 'a', cue: 'Kaffee', actId: 'wasser', time: '08:30' });
  state.parked.push({ id: 'p', text: 'Rechnung', ts: NOW });
  const copy = Core.sanitize(JSON.parse(JSON.stringify(state)));
  assert.deepEqual(copy, state);
  assert.equal(Core.sanitize({ hello: 1 }), null);
  assert.equal(Core.sanitize([]), null);
  assert.equal(Core.sanitize(null), null);
  const dirty = Core.sanitize({
    v: 1,
    entries: [{ id: 'x', cat: 'nope', day: '2026-01-01' }, { id: 'y', cat: 'care', day: 'yesterday' }, { id: 'z', cat: 'care', day: '2026-01-01', actual: 99 }],
    activities: [{ id: 'q' }],
    anchors: [{ cue: 'c', actId: 'a', time: '99:99' }],
    active: { cat: 'care' }
  });
  assert.equal(dirty.entries.length, 1);
  assert.equal(dirty.entries[0].actual, 10);
  assert.equal(dirty.activities.length, Core.defaultActivities().length);
  assert.equal(dirty.anchors[0].time, '09:00');
  assert.equal(dirty.active, null);
});

test('the comparison says nothing before five pairs and reports both directions', () => {
  const state = Core.createState();
  const talk = () => Core.insightText(Core.insights(state.entries));
  assert.match(talk().title, /Noch nichts/);
  for (let i = 0; i < 4; i++) logged(state, 'wasser', NOW + i * 1e6, 2, 6);
  assert.match(talk().title, /4 von 5/);
  logged(state, 'fenster', NOW + 9e6, 8, 3);
  assert.equal(talk().title, '4 von 5 Malen war es besser als gedacht');
  assert.match(talk().body, /\+2,2 Punkte.*Besser: 4, wie geschätzt: 0, schlechter: 1/);

  const worse = Core.createState();
  for (let i = 0; i < 6; i++) logged(worse, 'wasser', NOW + i * 1e6, 7, 4);
  const text = Core.insightText(Core.insights(worse.entries));
  assert.equal(text.title, '6 von 6 Malen war es schlechter als gedacht');
  assert.match(text.body, /−3 Punkte/);
});

test('entries without a guess or a rating are not compared', () => {
  const state = Core.createState();
  logged(state, 'wasser', NOW, null, 5);
  logged(state, 'wasser', NOW + 1e6, 5, null);
  assert.equal(Core.insights(state.entries).n, 0);
});

test('calendar file and link repeat daily and escape the user text', () => {
  const anchor = { id: 'a1', cue: 'Kaffee, fertig; gut', actId: 'wasser', time: '09:30' };
  const ics = Core.icsFor(anchor, 'Ein Glas Wasser', NOW);
  assert.match(ics, /RRULE:FREQ=DAILY/);
  assert.match(ics, /DTSTART:20261228T093000/);
  assert.ok(ics.includes('Wenn Kaffee\\, fertig\\; gut'));
  assert.ok(ics.split('\r\n').length > 10);
  const url = new URL(Core.googleCalendarUrl(anchor, 'Ein Glas Wasser', NOW));
  assert.equal(url.host, 'calendar.google.com');
  assert.equal(url.searchParams.get('recur'), 'RRULE:FREQ=DAILY');
  assert.equal(url.searchParams.get('dates'), '20261228T093000/20261228T094000');
});

test('a session left open for hours is noticed', () => {
  assert.equal(Core.isStale({ startedAt: NOW - 7 * 3600000, endedAt: null }, NOW), true);
  assert.equal(Core.isStale({ startedAt: NOW - 3600000, endedAt: null }, NOW), false);
  assert.equal(Core.isStale(null, NOW), false);
});

/* ---------- composer ---------- */

test('the same day gives the same song, another day another', () => {
  assert.deepEqual(Composer.buildSong('2026-12-27', 2), Composer.buildSong('2026-12-27', 2));
  const songs = new Set();
  for (let d = 1; d <= 30; d++) {
    const s = Composer.buildSong(`2026-11-${String(d).padStart(2, '0')}`, 2);
    songs.add(`${s.progression}|${s.riff}|${s.groove}|${s.bpm}`);
  }
  assert.ok(songs.size > 20, `only ${songs.size} different songs in 30 days`);
});

test('every note of every possible day is inside its bar and its instrument range', () => {
  const all = Object.fromEntries(Composer.INSTRUMENTS.map((i) => [i, { count: 2, tone: 0.6 }]));
  for (let d = 0; d < 400; d++) {
    const song = Composer.buildSong('day' + d, d % 4);
    assert.ok(song.bpm >= 65 && song.bpm <= 115);
    for (let bar = 0; bar < 16; bar++) {
      for (const e of Composer.barEvents(song, bar, all, { click: true, floor: true })) {
        assert.ok(e.beat >= 0 && e.beat < 4 && e.dur > 0 && e.beat + e.dur <= 4.001, JSON.stringify(e));
        assert.ok(e.vel > 0 && e.vel <= 1, JSON.stringify(e));
        assert.ok(Number.isInteger(e.midi) && e.midi >= 28 && e.midi <= 100, JSON.stringify(e));
      }
    }
  }
});

test('areas of life are instruments, a second piece adds notes', () => {
  const song = Composer.buildSong('2026-12-27', 2);
  const only = (count) => Composer.barEvents(song, 1, { drums: { count } });
  assert.ok(only(2).length > only(1).length);
  assert.ok(only(1).every((e) => e.inst === 'drums'));
  const layers = Composer.layersFromEntries([{ cat: 'body', actual: 8 }, { cat: 'body', actual: 4 }, { cat: 'people', actual: null }]);
  assert.equal(layers.drums.count, 2);
  assert.ok(Math.abs(layers.drums.tone - 0.6) < 1e-9);
  assert.equal(layers.voice.count, 1);
  assert.equal(layers.voice.tone, Composer.UNRATED_TONE);
});

test('the band grows the longer a session runs', () => {
  const earned = Composer.layersFromEntries([{ cat: 'body', actual: 7 }, { cat: 'care', actual: 7 }]);
  const names = (bar) => Object.keys(Composer.arrangement(bar, 'voice', earned).layers).sort();
  assert.deepEqual(names(0), ['voice']);
  assert.deepEqual(names(4), ['drums', 'voice']);
  assert.deepEqual(names(8), ['bass', 'drums', 'voice']);
  assert.equal(Composer.arrangement(16, 'voice', earned).layers.voice.count, 2);
  assert.equal(Composer.arrangement(0, 'voice', {}).extras.click, true);
});

test('the record draws exactly the notes that are played', () => {
  const song = Composer.buildSong('2026-12-27', 3);
  const entries = [{ id: '1', cat: 'body', actual: 9 }, { id: '2', cat: 'make', actual: null }, { id: '3', cat: 'body', actual: 3 }];
  const bands = Composer.recordBands(song, entries);
  assert.equal(bands.length, 3);
  const layers = Composer.layersFromEntries(entries);
  const played = [];
  for (let bar = 0; bar < 4; bar++) {
    for (const e of Composer.barEvents(song, bar, layers)) if (e.kind !== 'crash') played.push(`${e.inst}:${(bar * 4 + e.beat) / 16}:${Composer.noteHeight(e)}`);
  }
  const drawn = [];
  bands.forEach((b, i) => {
    const inst = Core.CATS[entries[i].cat].inst;
    for (const n of b.notes) drawn.push(`${inst}:${n.at}:${n.height}`);
  });
  assert.deepEqual(drawn.sort(), played.sort());
});

test('the tab matches the riff and stays on playable frets', () => {
  for (let d = 0; d < 100; d++) {
    const song = Composer.buildSong('tab' + d, 2);
    const blocks = Composer.tabFor(song);
    assert.equal(blocks.reduce((s, b) => s + b.times, 0), 4);
    for (const b of blocks) {
      const lines = b.text.split('\n');
      assert.equal(lines.length, 5);
      assert.ok(lines.slice(1).every((l) => l.length === 36), b.text);
      assert.ok((b.text.match(/\d+/g) || []).every((f) => f.length === 1), b.text);
    }
  }
});

test('the tab sounds the same notes the app plays', () => {
  const open_ = { G: 55, D: 50, A: 45, E: 40 };
  for (let d = 0; d < 100; d++) {
    const song = Composer.buildSong('pitch' + d, 2);
    const first = Composer.tabFor(song)[0].text.split('\n').slice(1);
    const lowest = first.reverse().find((l) => /\d/.test(l));
    assert.equal(open_[lowest[0]] + Number(lowest.match(/\d/)[0]), song.roots[0]);
  }
});

test('an entry keeps the energy it was started with, also across a reload', () => {
  const state = Core.createState();
  Core.startSession(state, state.activities[0], { energy: 3 }, NOW);
  const reloaded = Core.sanitize(JSON.parse(JSON.stringify(state)));
  assert.equal(Core.logSession(reloaded, 5, NOW + 24 * 3600000).energy, 3);
});

test('when nothing fits the energy level, the reason says so', () => {
  const state = Core.createState();
  state.activities.forEach((a) => (a.on = a.id === 'training'));
  assert.equal(Core.rank(state, NOW, 0)[0].reason, 'Braucht eigentlich mindestens „Voll“');
});

test('a file cannot invent categories out of object internals', () => {
  const raw = Core.createState();
  raw.activities.push({ id: 'x', name: 'x', cat: 'constructor' });
  raw.entries.push({ id: 'y', name: 'y', cat: 'toString', day: '2026-12-01' });
  raw.active = { name: 'z', cat: '__proto__', startedAt: NOW };
  const clean = Core.sanitize(JSON.parse(JSON.stringify(raw)));
  assert.equal(clean.activities.length, 20);
  assert.equal(clean.entries.length, 0);
  assert.equal(clean.active, null);
});
