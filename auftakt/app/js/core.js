/* Auftakt core: data model, proposals, comparison of guess and rating. No DOM, no audio. */
(function (root) {
  'use strict';

  const CATS = {
    body: { name: 'Bewegung', inst: 'drums', instName: 'Schlagzeug', ink: '#ff6f61' },
    care: { name: 'Versorgen', inst: 'bass', instName: 'Bass', ink: '#7b95ff' },
    make: { name: 'Schaffen', inst: 'guitar', instName: 'Gitarre', ink: '#ff9d3f' },
    people: { name: 'Verbinden', inst: 'voice', instName: 'Gesang', ink: '#ff7cc9' },
    joy: { name: 'Auftanken', inst: 'keys', instName: 'Flächen', ink: '#55e0bd' }
  };

  const ENERGY = ['Leer', 'Wenig', 'Geht', 'Voll'];

  const DEFAULTS = [
    ['wasser', 'Ein Glas Wasser trinken', 'Nur ein Glas holen', 'care', 0, 2],
    ['fenster', 'Fenster auf, zehn Atemzüge', 'Nur das Fenster öffnen', 'care', 0, 2],
    ['bad', 'Gesicht waschen und Zähne putzen', 'Nur ins Bad gehen', 'care', 0, 5],
    ['essen', 'Etwas essen', 'Nur in die Küche gehen', 'care', 0, 10],
    ['duschen', 'Duschen', 'Nur das Wasser anstellen', 'care', 1, 15],
    ['kochen', 'Etwas Warmes kochen', 'Eine Zutat schneiden', 'care', 2, 30],
    ['strecken', 'Aufstehen und strecken', 'Aufsetzen, Füße auf den Boden', 'body', 0, 2],
    ['block', 'Raus, einmal um den Block', 'Nur Schuhe anziehen', 'body', 1, 10],
    ['boxen', 'Drei Runden Schattenboxen', 'Eine Runde, ganz langsam', 'body', 2, 12],
    ['training', 'Training', 'Nur Sportsachen anziehen', 'body', 3, 45],
    ['raeumen', 'Fünf Dinge wegräumen', 'Ein Ding wegräumen', 'make', 1, 5],
    ['gitarre', 'Ein Riff üben', 'Nur die Gitarre in die Hand nehmen', 'make', 1, 10],
    ['spanisch', 'Fünf Minuten Spanisch', 'Drei Vokabeln ansehen', 'make', 1, 5],
    ['papier', 'Eine Mail oder ein Formular', 'Nur öffnen und lesen', 'make', 2, 15],
    ['schreiben', 'Jemandem schreiben', 'Nur ein Emoji schicken', 'people', 0, 3],
    ['anrufen', 'Jemanden anrufen', 'Nur den Kontakt raussuchen', 'people', 2, 15],
    ['song', 'Ein Lieblingslied mit geschlossenen Augen', 'Nur die erste Strophe', 'joy', 0, 5],
    ['singen', 'Laut mitsingen', 'Nur mitsummen', 'joy', 1, 5],
    ['lesen', 'Etwas lesen, das dich interessiert', 'Nur eine Seite', 'joy', 1, 10],
    ['zocken', 'Eine Runde spielen', 'Nur das Spiel starten', 'joy', 1, 20]
  ];

  const HOUR = 3600000;
  const DAY_STARTS_AT = 4;
  const STALE_SESSION_MS = 6 * HOUR;

  function defaultActivities() {
    return DEFAULTS.map(([id, name, small, cat, energy, minutes]) =>
      ({ id, name, small, cat, energy, minutes, on: true }));
  }

  function createState() {
    return {
      v: 1,
      settings: { sound: true, backup: false },
      activities: defaultActivities(),
      entries: [],
      parked: [],
      anchors: [],
      gone: [], // ids of deleted things, so no stored copy brings them back
      energy: { day: '', value: 1 },
      active: null
    };
  }

  const isObj = (x) => x !== null && typeof x === 'object' && !Array.isArray(x);
  const str = (x, max) => (typeof x === 'string' ? x.slice(0, max) : '');
  const num = (x, lo, hi, fallback) =>
    (typeof x === 'number' && Number.isFinite(x) ? Math.min(hi, Math.max(lo, x)) : fallback);
  const rating = (x) => (typeof x === 'number' && Number.isFinite(x) ? Math.round(Math.min(10, Math.max(0, x))) : null);
  const list = (x) => (Array.isArray(x) ? x.filter(isObj) : []);
  const isCat = (x) => typeof x === 'string' && Object.hasOwn(CATS, x);

  function cleanActive(a) {
    if (!isObj(a) || !isCat(a.cat) || !str(a.name, 120)) return null;
    const startedAt = num(a.startedAt, 1, 1e14, 0);
    if (!startedAt) return null;
    return {
      actId: str(a.actId, 60), name: str(a.name, 120), cat: a.cat, small: !!a.small,
      minutes: num(a.minutes, 1, 600, 5), predicted: rating(a.predicted), startedAt,
      endedAt: num(a.endedAt, 1, 1e14, null), finished: a.finished !== false,
      energy: Math.round(num(a.energy, 0, 3, 1))
    };
  }

  /* Accepts anything (stored data, an imported backup) and returns a usable state. */
  function sanitize(raw) {
    if (!isObj(raw) || raw.v !== 1) return null;
    const base = createState();
    const activities = list(raw.activities)
      .filter((a) => str(a.id, 60) && str(a.name, 120) && isCat(a.cat))
      .map((a) => ({
        id: str(a.id, 60), name: str(a.name, 120), small: str(a.small, 120), cat: a.cat,
        energy: Math.round(num(a.energy, 0, 3, 1)), minutes: Math.round(num(a.minutes, 1, 600, 5)),
        on: a.on !== false
      }));
    const entries = list(raw.entries)
      .filter((e) => str(e.id, 60) && isCat(e.cat) && /^\d{4}-\d{2}-\d{2}$/.test(e.day))
      .map((e) => ({
        id: str(e.id, 60), actId: str(e.actId, 60), name: str(e.name, 120), cat: e.cat, day: e.day,
        start: num(e.start, 0, 1e14, 0), seconds: Math.round(num(e.seconds, 0, 86400, 0)),
        predicted: rating(e.predicted), actual: rating(e.actual), small: !!e.small,
        finished: e.finished !== false, energy: Math.round(num(e.energy, 0, 3, 1))
      }));
    return {
      v: 1,
      settings: { sound: !(isObj(raw.settings) && raw.settings.sound === false), backup: isObj(raw.settings) && raw.settings.backup === true },
      activities: activities.length ? activities : base.activities,
      entries,
      parked: list(raw.parked).filter((p) => str(p.text, 300))
        .map((p) => ({ id: str(p.id, 60), text: str(p.text, 300), ts: num(p.ts, 0, 1e14, 0) })),
      anchors: list(raw.anchors).filter((a) => str(a.cue, 120) && str(a.actId, 60))
        .map((a) => ({
          id: str(a.id, 60), cue: str(a.cue, 120), actId: str(a.actId, 60),
          time: /^([01]\d|2[0-3]):[0-5]\d$/.test(a.time) ? a.time : '09:00'
        })),
      gone: (Array.isArray(raw.gone) ? raw.gone : []).filter((x) => typeof x === 'string').map((x) => x.slice(0, 60)).slice(-2000),
      energy: isObj(raw.energy)
        ? { day: str(raw.energy.day, 10), value: Math.round(num(raw.energy.value, 0, 3, 1)) }
        : base.energy,
      active: cleanActive(raw.active)
    };
  }

  const pad2 = (n) => String(n).padStart(2, '0');

  function isoDay(d) {
    return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
  }

  /* The day ends at 04:00, so a late night still belongs to the evening before. */
  function dayKey(ts) {
    const d = new Date(ts);
    if (d.getHours() < DAY_STARTS_AT) d.setDate(d.getDate() - 1);
    return isoDay(d);
  }

  function dayDate(key) {
    const [y, m, d] = key.split('-').map(Number);
    return new Date(y, m - 1, d, 12);
  }

  function hash(text) {
    let h = 2166136261;
    for (let i = 0; i < text.length; i++) {
      h ^= text.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    return h >>> 0;
  }

  function rng(seed) {
    let a = seed >>> 0;
    return function () {
      a = (a + 0x6d2b79f5) | 0;
      let t = Math.imul(a ^ (a >>> 15), 1 | a);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);

  const dayEntries = (state, day) => state.entries.filter((e) => e.day === day).sort((a, b) => a.start - b.start);

  /* Mean rating of one activity, pulled towards the middle while there is little data. */
  function felt(state, actId) {
    const rated = state.entries.filter((e) => e.actId === actId && e.actual !== null);
    const sum = rated.reduce((s, e) => s + e.actual, 0);
    return { n: rated.length, mean: rated.length ? sum / rated.length : null, shrunk: (sum + 15) / (rated.length + 3) };
  }

  /* Ordered proposals for this energy level, each with the reason shown to the user. */
  function rank(state, now, energy) {
    const day = dayKey(now);
    const today = dayEntries(state, day);
    const doneCats = new Set(today.map((e) => e.cat));
    let pool = state.activities.filter((a) => a.on && a.energy <= energy);
    const fits = pool.length > 0;
    if (!fits) pool = state.activities.filter((a) => a.on);
    return pool.map((act) => {
      const times = today.filter((e) => e.actId === act.id).length;
      const f = felt(state, act.id);
      const fresh = !doneCats.has(act.cat);
      const jitter = rng(hash(day + '|' + act.id))();
      const score = (fresh ? 2 : 0) + (f.shrunk - 5) * 0.5 - times * 4 - Math.abs(energy - act.energy) * 0.6 + jitter * 2;
      let reason = `Passt zu „${ENERGY[energy]}“`;
      if (f.n >= 2 && f.mean >= 6) reason = `Hat dir im Schnitt ${fmt(f.mean)} von 10 gegeben (${f.n}×)`;
      else if (fresh && today.length) reason = `Bringt heute erstmals ${CATS[act.cat].instName} dazu`;
      if (!fits) reason = `Braucht eigentlich mindestens „${ENERGY[act.energy]}“`;
      return { act, score, reason };
    }).sort((a, b) => b.score - a.score || a.act.id.localeCompare(b.act.id));
  }

  function startSession(state, act, opts, now) {
    state.active = {
      actId: act.id,
      name: opts.small && act.small ? act.small : act.name,
      cat: act.cat,
      small: !!(opts.small && act.small),
      minutes: opts.small && act.small ? Math.min(2, act.minutes) : act.minutes,
      predicted: rating(opts.predicted),
      startedAt: now,
      endedAt: null,
      finished: true,
      energy: Math.round(num(opts.energy, 0, 3, 1))
    };
    return state.active;
  }

  function endSession(state, finished, now) {
    if (!state.active) return null;
    state.active.endedAt = now;
    state.active.finished = !!finished;
    return state.active;
  }

  /* Turns the running session into an entry. Starting counts, finished or not. */
  function logSession(state, actual, now) {
    const a = state.active;
    if (!a) return null;
    const end = a.endedAt || now;
    const entry = {
      id: uid(), actId: a.actId, name: a.name, cat: a.cat, day: dayKey(a.startedAt), start: a.startedAt,
      seconds: Math.max(0, Math.min(86400, Math.round((end - a.startedAt) / 1000))),
      predicted: a.predicted, actual: rating(actual), small: a.small, finished: a.finished,
      energy: a.energy
    };
    state.entries.push(entry);
    state.active = null;
    return entry;
  }

  const isStale = (active, now) => !!active && !active.endedAt && now - active.startedAt > STALE_SESSION_MS;

  function insights(entries) {
    const pairs = entries.filter((e) => e.predicted !== null && e.actual !== null);
    const better = pairs.filter((e) => e.actual > e.predicted).length;
    const worse = pairs.filter((e) => e.actual < e.predicted).length;
    const meanDiff = pairs.length ? pairs.reduce((s, e) => s + e.actual - e.predicted, 0) / pairs.length : 0;
    const groups = new Map();
    for (const e of pairs) {
      const key = e.actId + '|' + e.name;
      const g = groups.get(key) || { name: e.name, cat: e.cat, n: 0, predicted: 0, actual: 0 };
      g.n++;
      g.predicted += e.predicted;
      g.actual += e.actual;
      groups.set(key, g);
    }
    const byActivity = [...groups.values()]
      .map((g) => ({ ...g, predicted: g.predicted / g.n, actual: g.actual / g.n }))
      .sort((a, b) => b.n - a.n || b.actual - a.actual);
    return { pairs, n: pairs.length, better, worse, same: pairs.length - better - worse, meanDiff, byActivity };
  }

  const MIN_PAIRS = 5;

  function insightText(r) {
    if (!r.n) {
      return { title: 'Noch nichts zu vergleichen', body: 'Tippe vor dem Anzählen auf den Bund, der zu deiner Erwartung passt. Danach fragt die App, wie es wirklich war.' };
    }
    if (r.n < MIN_PAIRS) {
      return { title: `${r.n} von ${MIN_PAIRS} Vergleichen`, body: 'Ab fünf steht hier, was sich zeigt. Vorher wäre es Zufall.' };
    }
    const signed = (x) => (x > 0 ? '+' : x < 0 ? '−' : '±') + fmt(Math.abs(x));
    const tail = `Im Schnitt ${signed(r.meanDiff)} Punkte. Besser: ${r.better}, wie geschätzt: ${r.same}, schlechter: ${r.worse}.`;
    if (r.better > r.n / 2) return { title: `${r.better} von ${r.n} Malen war es besser als gedacht`, body: tail };
    if (r.worse > r.n / 2) {
      return { title: `${r.worse} von ${r.n} Malen war es schlechter als gedacht`, body: `${tail} Auch das zählt: Vielleicht sind die Schritte zu groß oder es sind die falschen.` };
    }
    return { title: 'Gemischtes Bild', body: tail };
  }

  function fmt(x) {
    return (Math.round(x * 10) / 10).toString().replace('.', ',');
  }

  const icsText = (s) => String(s).replace(/\\/g, '\\\\').replace(/\r?\n/g, '\\n').replace(/([,;])/g, '\\$1');

  function calendarParts(anchor, activityName, now) {
    const [h, m] = anchor.time.split(':').map(Number);
    const start = new Date(now);
    start.setHours(h, m, 0, 0);
    if (start.getTime() <= now) start.setDate(start.getDate() + 1);
    const stamp = (d) => `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}T${pad2(d.getHours())}${pad2(d.getMinutes())}00`;
    return {
      title: `Auftakt: ${activityName}`,
      details: `Wenn ${anchor.cue}, dann: ${activityName}. Nur anfangen reicht.`,
      start: stamp(start),
      end: stamp(new Date(start.getTime() + 10 * 60000))
    };
  }

  function icsFor(anchor, activityName, now) {
    const p = calendarParts(anchor, activityName, now);
    return ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//Auftakt//DE', 'BEGIN:VEVENT',
      `UID:${anchor.id}@auftakt`, `DTSTAMP:${p.start}`, `DTSTART:${p.start}`, `DTEND:${p.end}`, 'RRULE:FREQ=DAILY',
      `SUMMARY:${icsText(p.title)}`, `DESCRIPTION:${icsText(p.details)}`,
      'BEGIN:VALARM', 'ACTION:DISPLAY', `DESCRIPTION:${icsText(p.title)}`, 'TRIGGER:PT0M', 'END:VALARM',
      'END:VEVENT', 'END:VCALENDAR', ''].join('\r\n');
  }

  function googleCalendarUrl(anchor, activityName, now) {
    const p = calendarParts(anchor, activityName, now);
    const q = new URLSearchParams({
      action: 'TEMPLATE', text: p.title, details: p.details, dates: `${p.start}/${p.end}`, recur: 'RRULE:FREQ=DAILY'
    });
    return 'https://calendar.google.com/calendar/render?' + q.toString();
  }

  const api = {
    CATS, ENERGY, MIN_PAIRS, defaultActivities, createState, sanitize, dayKey, dayDate, isoDay, hash, rng, uid,
    dayEntries, felt, rank, startSession, endSession, logSession, isStale, insights, insightText, fmt,
    icsFor, googleCalendarUrl
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.AuftaktCore = api;
})(typeof window !== 'undefined' ? window : globalThis);
