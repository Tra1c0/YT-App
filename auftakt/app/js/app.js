/* Auftakt UI. User text only ever reaches the page as text nodes. */
(function () {
  'use strict';

  const Core = window.AuftaktCore;
  const Composer = window.AuftaktComposer;
  const Audio_ = window.AuftaktAudio;
  const Record = window.AuftaktRecord;
  const Cloud = window.AuftaktCloud;
  const KEY = 'auftakt.v1';
  const VIEWS = ['heute', 'platten', 'abgleich', 'repertoire'];
  const WEEKDAYS = ['So', 'Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa'];
  const MONTHS = ['Januar', 'Februar', 'März', 'April', 'Mai', 'Juni', 'Juli', 'August', 'September', 'Oktober', 'November', 'Dezember'];

  const $ = (sel, root) => (root || document).querySelector(sel);
  const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
  const engine = Audio_.createEngine();

  function h(tag, props, ...kids) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(props || {})) {
      if (v === null || v === undefined || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
      else if (k === 'value') el.value = v;
      else el.setAttribute(k, v === true ? '' : String(v));
    }
    el.append(...kids.flat(Infinity).filter((c) => c !== null && c !== undefined && c !== false));
    return el;
  }

  function svg(tag, attrs, ...kids) {
    const el = document.createElementNS('http://www.w3.org/2000/svg', tag);
    for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, v);
    el.append(...kids.flat(Infinity).filter(Boolean));
    return el;
  }

  /* ---------- storage ---------- */

  let storageOk = true;
  let notice = '';

  function load() {
    let raw = null;
    try {
      raw = localStorage.getItem(KEY);
    } catch (err) {
      storageOk = false;
    }
    if (raw === null) return Core.createState();
    try {
      const clean = Core.sanitize(JSON.parse(raw));
      if (clean) return clean;
    } catch (err) { /* handled below */ }
    // Never overwrite something unreadable: put it aside first.
    try {
      localStorage.setItem(KEY + '.unreadable', raw);
    } catch (err) { /* nothing left to try */ }
    notice = 'Die gespeicherten Daten waren nicht lesbar. Sie liegen noch im Browser, hier beginnt eine neue Liste.';
    return Core.createState();
  }

  let state = load();

  function save() {
    try {
      localStorage.setItem(KEY, JSON.stringify(state));
      storageOk = true;
    } catch (err) {
      storageOk = false;
    }
    showNotice();
    if (state.settings.backup) schedulePush();
  }

  function showNotice() {
    const text = !storageOk
      ? 'Speichern geht in diesem Browser gerade nicht. Was du jetzt einträgst, ist beim nächsten Öffnen weg.'
      : notice;
    $('#notice').textContent = text;
    $('#notice').hidden = !text;
  }

  /* ---------- optional copy in the account ---------- */

  let hasAccount = false;
  const cloudReady = Cloud.open().then((collection) => {
    hasAccount = !!collection;
    return collection;
  });
  const sent = new Map();
  let synced = false; // nothing is written before the stored copy has been read once
  let pushTimer = null;
  let pushing = Promise.resolve();

  /* Adds what only the stored copy has, without replacing the objects the screen is holding. */
  function adopt(merged) {
    if (Cloud.isUntouched(state)) state.activities = merged.activities;
    state.gone = merged.gone;
    for (const key of ['activities', 'anchors', 'parked', 'entries']) {
      const have = new Set(state[key].map((x) => x.id));
      state[key].push(...merged[key].filter((x) => !have.has(x.id)));
    }
  }

  function schedulePush() {
    clearTimeout(pushTimer);
    pushTimer = setTimeout(pushNow, 1500);
  }

  function pushNow() {
    clearTimeout(pushTimer);
    pushing = pushing.then(async () => {
      const collection = await cloudReady;
      if (!collection || !state.settings.backup) return;
      if (!synced) {
        const before = state.entries.length;
        adopt(Cloud.merge(state, await Cloud.read(collection)));
        synced = true;
        if (state.entries.length !== before) {
          save();
          render();
        }
      }
      await Cloud.write(collection, state, sent);
    }).catch((err) => {
      console.warn('backup failed', err);
      toast('Die Kopie im Konto ist gerade nicht erreichbar. Auf dem Gerät ist alles gespeichert.');
    });
    return pushing;
  }

  async function enableBackup() {
    const collection = await cloudReady;
    if (!collection) return;
    try {
      adopt(Cloud.merge(state, await Cloud.read(collection)));
    } catch (err) {
      return toast('Das Konto antwortet gerade nicht. Nichts wurde geändert.');
    }
    synced = true;
    state.settings.backup = true;
    save();
    render();
    pushNow();
    toast('Ab jetzt liegt eine Kopie in deinem Konto.');
  }

  /* Deleting and taking it back; the list of deleted ids keeps a stored copy from undoing it. */
  const forget = (id) => { state.gone.push(id); };
  const recall = (id) => { state.gone = state.gone.filter((x) => x !== id); };

  function eraseBackup() {
    clearTimeout(pushTimer);
    pushing = pushing.then(async () => {
      const collection = await cloudReady;
      if (!collection) return;
      const had = await Cloud.erase(collection);
      sent.clear();
      synced = false;
      if (had) toast('Die Kopie im Konto ist gelöscht.');
    }).catch(() => toast('Die Kopie im Konto ließ sich nicht löschen. Versuch es später noch einmal.'));
  }

  function disableBackup() {
    state.settings.backup = false;
    save();
    render();
    confirmSheet('Kopie auch löschen?', 'Es wird nichts mehr ins Konto geschrieben. Die bisherige Kopie bleibt dort, bis du sie löschst.', 'Kopie im Konto löschen', eraseBackup, 'Behalten');
  }

  /* ---------- small helpers ---------- */

  const ui = { view: 'heute', pick: 0, small: false, chosen: null, month: null };

  const todayKey = () => Core.dayKey(Date.now());
  const energyNow = () => (state.energy.day === todayKey() ? state.energy.value : 1);
  const entriesOf = (day) => Core.dayEntries(state, day);
  const activity = (id) => state.activities.find((a) => a.id === id);
  const songFor = (day) => {
    const list = entriesOf(day);
    return Composer.buildSong(day, list.length ? list[0].energy : energyNow());
  };

  function longDay(key) {
    const d = Core.dayDate(key);
    return `${WEEKDAYS[d.getDay()]}, ${d.getDate()}. ${MONTHS[d.getMonth()]}`;
  }

  const clockText = (seconds) => `${Math.floor(seconds / 60)}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`;
  const durationText = (seconds) => (seconds < 60 ? `${seconds} Sek.` : `${Math.round(seconds / 60)} Min.`);
  const pieces = (n) => (n === 1 ? '1 Stück' : `${n} Stücke`);

  let toastTimer = null;
  function toast(text, action, run) {
    const box = $('#toast');
    const dialog = $('#sheet');
    (dialog.open ? dialog : document.body).append(box); // a modal sheet covers everything outside it
    box.replaceChildren(h('span', null, text), action ? h('button', { type: 'button', onclick: () => { box.hidden = true; run(); } }, action) : '');
    box.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (box.hidden = true), action ? 8000 : 4000);
  }

  /* On the start screen the guess scale has to stay above the fold, so short screens get a smaller record. */
  function recordSize(max) {
    const h_ = window.innerHeight;
    const share = window.innerWidth >= 900 ? 0.66 : h_ < 700 ? 0.22 : h_ < 800 ? 0.28 : 0.32;
    return Math.round(Math.max(140, Math.min(window.innerWidth - 36, max, h_ * share)));
  }

  /* ---------- sound switch ---------- */

  function paintSound() {
    for (const b of document.querySelectorAll('[data-sound]')) {
      b.textContent = state.settings.sound ? 'Ton an' : 'Ton aus';
      b.setAttribute('aria-pressed', String(state.settings.sound));
    }
  }

  function toggleSound() {
    state.settings.sound = !state.settings.sound;
    engine.setMuted(!state.settings.sound);
    paintSound();
    save();
  }

  function applySound() {
    engine.setMuted(!state.settings.sound);
    paintSound();
  }

  function unlockSound() {
    engine.setMuted(!state.settings.sound);
    engine.unlock();
  }

  /* ---------- playing saved days ---------- */

  let playingDay = null; // { day, days }

  function dayBars(days, barsPerDay) {
    const songs = days.map((day) => ({ song: songFor(day), layers: Composer.layersFromEntries(entriesOf(day)) }));
    return (i) => {
      let k = 0;
      let bar = i;
      if (barsPerDay) {
        k = Math.floor(i / barsPerDay);
        bar = i % barsPerDay;
        if (k >= songs.length) return null;
      }
      const { song, layers } = songs[k];
      return { bpm: song.bpm, layers, day: days[k], events: Composer.barEvents(song, bar, layers, { floor: true }) };
    };
  }

  function playDays(days, barsPerDay) {
    unlockSound();
    playingDay = { days };
    engine.play(dayBars(days, barsPerDay), { onEnd: () => stopDay() });
    if (!state.settings.sound) toast('Der Ton ist aus.', 'Anschalten', toggleSound);
    refreshPlayButtons();
    animate();
  }

  function stopDay() {
    if (!playingDay) return;
    playingDay = null;
    engine.stop();
    refreshPlayButtons();
    paintRecords();
  }

  const PLAY_LABELS = { day: ['Abspielen', 'Stopp'], week: ['Die letzten sieben Tage am Stück', 'Stopp'] };
  const playLabel = (kind) => PLAY_LABELS[kind][playingDay ? 1 : 0];

  function refreshPlayButtons() {
    for (const b of document.querySelectorAll('[data-play]')) b.textContent = playLabel(b.dataset.play);
  }

  /* ---------- record views and animation ---------- */

  const painters = new Set(); // functions that redraw a moving record; dropped once detached
  let frame = null;

  function paintRecords() {
    for (const p of painters) {
      if (!p.canvas.isConnected) painters.delete(p);
      else p.paint();
    }
  }

  function animate() {
    if (frame) return;
    const tick = () => {
      paintRecords();
      frame = engine.isPlaying() && painters.size ? requestAnimationFrame(tick) : null;
    };
    frame = requestAnimationFrame(tick);
  }

  const loopPhase = (pos) => ((pos.index % Composer.LOOP_BARS) * 4 + pos.beat) / (Composer.LOOP_BARS * 4);

  function dayLabel(day) {
    const d = Core.dayDate(day);
    return { big: String(d.getDate()), small: `${WEEKDAYS[d.getDay()]} · ${MONTHS[d.getMonth()].slice(0, 3)}` };
  }

  function dayRecord(canvas, day, size) {
    canvas.style.setProperty('--size', size + 'px');
    const bands = Composer.recordBands(songFor(day), entriesOf(day));
    const painter = {
      canvas,
      paint() {
        const pos = playingDay ? engine.position() : null;
        const mine = pos && pos.bar.day === day;
        const phase = mine ? loopPhase(pos) : null;
        Record.draw(canvas, {
          size, bands, label: dayLabel(day), arm: !!mine,
          phase: reducedMotion.matches ? null : phase
        });
      }
    };
    painters.add(painter);
    painter.paint();
    if (document.fonts) document.fonts.ready.then(() => canvas.isConnected && painter.paint());
  }

  /* ---------- the fretboard rating control ---------- */

  function fretboard(label, onPick) {
    const board = h('div', { class: 'fret', role: 'group', 'aria-label': label }, h('span', { class: 'string', 'aria-hidden': 'true' }));
    const scale = [40, 43, 45, 47, 50, 52, 55, 57, 59, 62, 64];
    let done = false;
    for (let v = 0; v <= 10; v++) {
      const b = h('button', {
        type: 'button', 'aria-label': `${v} von 10`,
        onclick: () => {
          if (done) return;
          done = true;
          b.classList.add('hit');
          board.classList.add('ringing');
          engine.pluck(scale[v] + 24);
          onPick(v);
        }
      }, String(v));
      board.append(b);
    }
    return h('div', null, board, h('div', { class: 'fret-ends' }, h('span', null, 'gar nicht'), h('span', null, 'richtig gut')));
  }

  /* ---------- today ---------- */

  function currentProposal() {
    const ranked = Core.rank(state, Date.now(), energyNow());
    if (ui.chosen) {
      const act = activity(ui.chosen);
      if (act) return { act, reason: 'Selbst gewählt', count: ranked.length };
      ui.chosen = null;
    }
    if (!ranked.length) return null;
    const item = ranked[ui.pick % ranked.length];
    return { ...item, count: ranked.length };
  }

  function viewToday() {
    const day = todayKey();
    const done = entriesOf(day);
    const size = recordSize(window.innerWidth >= 900 ? 520 : 330);
    const canvas = h('canvas', { class: 'record', 'aria-hidden': 'true' });
    const record = h('button', {
      type: 'button', class: 'record-btn',
      'aria-label': done.length ? 'Heutige Platte abspielen oder stoppen' : 'Heutige Platte, noch leer',
      onclick: () => {
        if (!done.length) return toast('Noch leer. Das erste Stück füllt den ersten Ring.');
        if (playingDay) stopDay();
        else playDays([day]);
      }
    }, canvas);
    const names = [...new Set(done.map((e) => Core.CATS[e.cat].instName))];
    const status = done.length
      ? `${pieces(done.length)} heute: ${names.join(', ')}. Tippe die Platte an.`
      : state.entries.length ? 'Die Platte von heute ist noch leer. Das ist in Ordnung.' : 'Deine erste Platte. Alles, was du anfängst, wird hineingeschnitten.';
    const left = h('div', null, record, h('p', { class: 'status' }, status));
    queueMicrotask(() => dayRecord(canvas, day, size));

    return h('section', { class: 'today' }, left, h('div', null,
      levelPicker(), proposalBlock(), anchorHint(), parkedBlock()));
  }

  function levelPicker() {
    const value = energyNow();
    return h('div', { class: 'level', role: 'group', 'aria-label': 'Wie voll ist dein Akku?' },
      h('span', null, 'Akku'),
      Core.ENERGY.map((name, i) => h('button', {
        type: 'button', class: i <= value ? 'lit' : '', 'aria-pressed': String(i === value),
        onclick: () => {
          state.energy = { day: todayKey(), value: i };
          ui.pick = 0;
          ui.small = false;
          ui.chosen = null;
          save();
          render();
        }
      }, h('i', { style: `height:${8 + i * 7}px` }), name)));
  }

  function proposalBlock() {
    const p = currentProposal();
    if (!p) {
      const any = state.activities.length > 0;
      return h('div', { class: 'proposal stack' }, h('h1', null, any ? 'Alles ist ausgeschaltet' : 'Dein Repertoire ist leer'),
        h('a', { class: 'btn', href: '#repertoire' }, any ? 'Im Repertoire einschalten' : 'Ein Stück hinzufügen'));
    }
    const { act } = p;
    const small = ui.small && !!act.small;
    const name = small ? act.small : act.name;
    const minutes = small ? Math.min(2, act.minutes) : act.minutes;
    const start = (predicted) => startCount(act, { small, predicted });
    return h('div', { class: 'proposal' },
      h('h1', null, name),
      h('p', { class: 'why' }, h('span', { class: 'ink', style: `background:${Core.CATS[act.cat].ink}` }),
        h('span', null, `${minutes} Min. · ${p.reason}`)),
      h('div', { class: 'swap' },
        act.small ? h('button', { type: 'button', 'data-key': 'small', 'aria-pressed': String(small), onclick: () => { ui.small = !ui.small; render(); } }, small ? 'Wieder normal' : 'Kleiner') : null,
        h('button', {
          type: 'button',
          onclick: () => {
            if (ui.chosen) ui.chosen = null;
            else ui.pick = (ui.pick + 1) % Math.max(1, p.count);
            ui.small = false;
            render();
          }
        }, 'Anderes'),
        h('button', { type: 'button', onclick: openPicker }, 'Selbst wählen')),
      h('p', { class: 'ask' }, 'Wie gut wird dir das tun? Antippen zählt an.'),
      fretboard('Schätzung von 0 bis 10, startet den Einzähler', (v) => start(v)),
      h('div', { class: 'row row-center' }, h('button', { type: 'button', class: 'link', onclick: () => start(null) }, 'Ohne Schätzung anzählen')),
      energyNow() === 0 ? h('div', { class: 'row row-center' }, h('button', { type: 'button', class: 'link', onclick: openHelp }, 'Mehr als nur leer? Hier sind Menschen, die man anrufen kann.')) : null);
  }

  function anchorHint() {
    if (!state.anchors.length) return null;
    const now = new Date();
    const minutes = now.getHours() * 60 + now.getMinutes();
    const distance = (a) => {
      const [hh, mm] = a.time.split(':').map(Number);
      return Math.abs(hh * 60 + mm - minutes);
    };
    const anchor = [...state.anchors].sort((a, b) => distance(a) - distance(b))[0];
    const act = activity(anchor.actId);
    if (!act) return null;
    return h('button', { type: 'button', class: 'anchor-hint', onclick: () => { ui.chosen = act.id; ui.small = false; render(); } },
      `Dein Anker: Wenn ${anchor.cue}, dann: ${act.name}`);
  }

  function parkedBlock() {
    if (!state.parked.length) return null;
    return h('div', { class: 'parked' }, h('p', { class: 'ask' }, 'Geparkte Gedanken'),
      h('ul', null, state.parked.map((p) => h('li', null, h('span', null, p.text),
        h('button', {
          type: 'button', class: 'link', 'aria-label': `„${p.text}“ erledigt`,
          onclick: () => {
            const at = state.parked.findIndex((x) => x.id === p.id);
            if (at < 0) return render();
            state.parked.splice(at, 1);
            forget(p.id);
            save();
            render();
            toast('Gedanke abgehakt.', 'Zurückholen', () => { state.parked.splice(at, 0, p); recall(p.id); save(); render(); });
          }
        }, 'Weg damit')))));
  }

  function openPicker() {
    openSheet('Selbst wählen', () => Object.entries(Core.CATS).map(([cat, info]) => {
      const list = state.activities.filter((a) => a.on && a.cat === cat);
      if (!list.length) return null;
      return h('div', null, h('h3', { class: 'row' }, h('span', { class: 'ink', style: `background:${info.ink}` }), info.name),
        h('ul', { class: 'plain' }, list.map((a) => h('li', { class: 'item' },
          h('button', { type: 'button', class: 'item-main', onclick: () => { ui.chosen = a.id; ui.small = false; closeSheet(); render(); } },
            a.name, h('span', null, `${a.minutes} Min.`))))));
    }));
  }

  /* ---------- stage: count-in, session, rating, reveal ---------- */

  let stageTimers = [];
  let parkDraft = '';
  let wakeLock = null;

  let settleTimer = null;

  /* A screen that has just changed ignores the second half of a double tap. */
  function settle() {
    document.body.classList.add('settling');
    clearTimeout(settleTimer);
    settleTimer = setTimeout(() => document.body.classList.remove('settling'), 450);
  }

  function focusHeading(el) {
    if (!el) return;
    el.setAttribute('tabindex', '-1');
    el.focus({ preventScroll: true });
  }

  function openStage(...content) {
    settle();
    if ($('#toast button')) $('#toast').hidden = true; // an undo offer belongs to the screen before
    const stage = $('#stage');
    stage.replaceChildren(h('div', { class: 'stage-inner' }, content));
    stage.hidden = false;
    stage.scrollTop = 0;
    document.body.classList.add('staged');
    $('#app').inert = true;
    focusHeading($('h2', stage));
  }

  function clearStageTimers() {
    stageTimers.forEach(clearTimeout);
    stageTimers.forEach(clearInterval);
    stageTimers = [];
  }

  function closeStage() {
    clearStageTimers();
    releaseWake();
    const stage = $('#stage');
    stage.hidden = true;
    stage.replaceChildren();
    document.body.classList.remove('staged');
    $('#app').inert = false;
    settle();
    render();
    focusHeading($('#view h1'));
  }

  async function keepAwake() {
    try {
      const lock = await navigator.wakeLock.request('screen');
      if (!$('#park')) return lock.release(); // the session was left while we waited
      wakeLock = lock;
    } catch (err) {
      wakeLock = null;
    }
  }

  function releaseWake() {
    if (wakeLock) wakeLock.release().catch(() => {});
    wakeLock = null;
  }

  function buzz(ms) {
    try {
      if (navigator.vibrate) navigator.vibrate(ms);
    } catch (err) { /* not allowed here */ }
  }

  function startCount(act, opts) {
    stopDay();
    unlockSound();
    const energy = energyNow();
    const { song, barAt } = sessionMix(todayKey(), act.cat, energy);
    const { beats, downbeat } = engine.countIn(song.bpm);
    engine.prepare(barAt, 20);
    const numeral = h('p', { class: 'count', 'aria-live': 'assertive' }, ' ');
    const dots = [0, 1, 2, 3].map(() => h('i'));
    openStage(
      h('h2', null, opts.small && act.small ? act.small : act.name),
      numeral,
      h('div', { class: 'dots' }, dots),
      h('p', { class: 'dim' }, 'Nach der Vier fängst du an.'),
      h('div', { class: 'row row-center' }, h('button', {
        type: 'button', class: 'btn',
        onclick: () => { engine.stop(0.05); closeStage(); }
      }, 'Stopp')));
    beats.forEach((at, i) => {
      stageTimers.push(setTimeout(() => {
        numeral.textContent = String(i + 1);
        numeral.classList.remove('beat');
        void numeral.offsetWidth;
        numeral.classList.add('beat');
        dots[i].classList.add('on');
        buzz(i ? 25 : 45);
      }, at * 1000));
    });
    stageTimers.push(setTimeout(() => {
      clearStageTimers();
      Core.startSession(state, act, { ...opts, energy }, Date.now());
      ui.pick = 0;
      ui.small = false;
      ui.chosen = null;
      save();
      showSession(true);
    }, Math.max(0, downbeat - 0.1) * 1000));
  }

  function sessionMix(day, cat, energy) {
    const earlier = entriesOf(day);
    const song = Composer.buildSong(day, earlier.length ? earlier[0].energy : energy);
    const inst = Core.CATS[cat].inst;
    const earned = Composer.layersFromEntries(earlier);
    const barAt = (i) => {
      const a = Composer.arrangement(i, inst, earned);
      return { bpm: song.bpm, layers: a.layers, events: Composer.barEvents(song, i, a.layers, a.extras) };
    };
    return { earlier, song, inst, earned, barAt };
  }

  function showSession(withSound) {
    const active = state.active;
    if (!active) return closeStage();
    const day = Core.dayKey(active.startedAt);
    const { earlier, song, inst, earned, barAt } = sessionMix(day, active.cat, active.energy);
    if (withSound) {
      engine.play(barAt, { delay: 0.1 });
      keepAwake();
    }

    const bands = Composer.recordBands(song, earlier.concat({ id: 'now', cat: active.cat, actual: null }));
    const size = recordSize(320);
    const canvas = h('canvas', { class: 'record', 'aria-hidden': 'true' });
    canvas.style.setProperty('--size', size + 'px');
    const time = h('p', { class: 'time' }, '0:00');
    const hint = h('p', { class: 'dim small', 'aria-live': 'polite' }, `Geplant: ${active.minutes} Min. Aufhören darfst du jederzeit.`);
    const insts = [...new Set([inst, ...Object.keys(earned)])];
    const names = Object.fromEntries(Object.values(Core.CATS).map((c) => [c.inst, c]));
    const chips = insts.map((i) => h('span', { 'data-inst': i }, h('i', { class: 'ink', style: `background:${names[i].ink}` }), names[i].instName));
    const park = h('input', { id: 'park', type: 'text', value: parkDraft, maxlength: '300', placeholder: 'Gedanke im Kopf? Parken', 'aria-label': 'Gedanke parken', autocomplete: 'off' });
    const parkIt = (e) => {
      e.preventDefault();
      const text = park.value.trim();
      if (!text) return;
      state.parked.push({ id: Core.uid(), text, ts: Date.now() });
      park.value = '';
      parkDraft = '';
      save();
      toast('Geparkt. Der Gedanke wartet auf der Startseite.');
    };

    const painter = {
      canvas,
      paint() {
        const pos = engine.position();
        const layers = pos ? pos.bar.layers : {};
        const progress = Math.min(1, (Date.now() - active.startedAt) / (active.minutes * 60000));
        const lastOfKind = bands.length - 1;
        const playingBands = bands.map((b, i) => {
          const layer = layers[Core.CATS[i === lastOfKind ? active.cat : earlier[i].cat].inst];
          return { ...b, live: !!layer };
        });
        Record.draw(canvas, {
          size, bands: playingBands, arm: !!pos, label: dayLabel(day), reveal: progress, ghost: true,
          phase: pos && !reducedMotion.matches ? loopPhase(pos) : null
        });
        for (const chip of chips) chip.classList.toggle('in', !!layers[chip.dataset.inst]);
      }
    };
    painters.clear();
    painters.add(painter);

    const sound = h('button', { type: 'button', class: 'head-btn', 'data-sound': '', onclick: toggleSound });
    const resume = h('button', {
      type: 'button', class: 'btn', hidden: withSound,
      onclick: () => { resume.hidden = true; unlockSound(); engine.play(barAt); engine.prepare(barAt, 20); keepAwake(); animate(); }
    }, 'Musik weiterspielen');

    openStage(
      h('h2', null, active.name),
      canvas,
      time,
      h('div', { class: 'band' }, chips),
      hint,
      resume,
      h('button', { type: 'button', class: 'btn btn-primary', onclick: () => finish(true, song) }, 'Fertig'),
      h('div', { class: 'row row-center' },
        h('button', { type: 'button', class: 'btn', onclick: () => finish(false, song) }, 'Aufhören, zählt trotzdem'),
        sound),
      h('form', { class: 'park', onsubmit: parkIt }, park, h('button', { type: 'submit', class: 'btn' }, 'Parken')),
      h('button', { type: 'button', class: 'link', onclick: () => discard() }, 'War ein Versehen, verwerfen'));
    paintSound();

    const update = () => {
      const seconds = (Date.now() - active.startedAt) / 1000;
      time.textContent = clockText(seconds);
      if (seconds >= active.minutes * 60) hint.textContent = `Die ${active.minutes} Min. sind rum. Weiter geht auch.`;
      if (!engine.isPlaying()) painter.paint();
    };
    stageTimers.push(setInterval(update, 500));
    update();
    animate();
  }

  /* Text typed into the parking field but not sent yet is still a thought worth keeping. */
  function keepThought() {
    const field = $('#park');
    const text = field ? field.value.trim() : '';
    if (text) state.parked.push({ id: Core.uid(), text, ts: Date.now() });
    if (field) field.value = '';
    parkDraft = '';
  }

  function finish(finished, song) {
    keepThought();
    clearStageTimers();
    releaseWake();
    Core.endSession(state, finished, Date.now());
    save();
    if (finished) engine.ending(song.roots[0]);
    else engine.stop(0.6);
    showRating();
  }

  function discard(late) {
    const dropped = state.active;
    keepThought();
    engine.stop(0.2);
    state.active = null;
    save();
    closeStage();
    toast('Verworfen.', 'Zurückholen', () => {
      if (!$('#stage').hidden || state.active) return; // something else is running by now
      state.active = dropped;
      save();
      if (dropped.endedAt) showRating(late);
      else showSession(false);
    });
  }

  /* The guess stays hidden here, so it does not pull the rating towards itself. */
  function showRating(late) {
    const active = state.active;
    if (!active) return closeStage();
    painters.clear();
    const record = (actual) => {
      if (!state.active) return; // a second tap while the first was still ringing
      const entry = Core.logSession(state, actual, Date.now());
      save();
      showReveal(entry);
    };
    openStage(
      h('h2', null, late ? `„${active.name}“ ist noch offen` : 'Und wie war es wirklich?'),
      h('p', { class: 'dim' }, late ? 'Das ist eine Weile her. Wie war es, soweit du dich erinnerst?' : active.name),
      fretboard('Bewertung von 0 bis 10', (v) => stageTimers.push(setTimeout(() => record(v), 260))),
      h('button', { type: 'button', class: 'btn', onclick: () => record(null) }, 'Ohne Bewertung eintragen'),
      h('button', { type: 'button', class: 'link', onclick: () => discard(late) }, 'Nicht eintragen'));
  }

  function verdict(entry) {
    const { predicted: p, actual: a } = entry;
    if (a === null) return { title: 'Eingeschnitten', body: 'Der neue Ring ist auf deiner Platte.' };
    if (p === null) return { title: `${a} von 10`, body: 'Der neue Ring ist auf deiner Platte.' };
    const diff = a - p;
    const points = Math.abs(diff) === 1 ? '1 Punkt' : `${Math.abs(diff)} Punkte`;
    const body = diff > 0 ? `${points} besser als gedacht.` : diff < 0 ? `${points} schlechter als gedacht. Gut zu wissen, und angefangen hast du trotzdem.` : 'Genau wie gedacht.';
    return { title: `Geschätzt ${p}. Wirklich ${a}.`, body };
  }

  function showReveal(entry) {
    const day = entry.day;
    const list = entriesOf(day);
    const ordered = list.filter((e) => e.id !== entry.id).concat(entry);
    const song = songFor(day);
    const bands = Composer.recordBands(song, ordered);
    const size = recordSize(320);
    const canvas = h('canvas', { class: 'record', 'aria-hidden': 'true' });
    canvas.style.setProperty('--size', size + 'px');
    const text = verdict(entry);
    openStage(
      canvas,
      h('h2', null, text.title),
      h('p', { class: 'verdict' }, text.body),
      h('p', { class: 'dim small' }, `Jetzt in deinem Stück von ${day === todayKey() ? 'heute' : longDay(day)}: ${Core.CATS[entry.cat].instName}.`),
      h('button', { type: 'button', class: 'btn btn-primary', onclick: () => { stopDay(); closeStage(); window.scrollTo(0, 0); } }, 'Weiter'));

    const began = performance.now() + 300;
    const painter = {
      canvas,
      paint() {
        const reveal = reducedMotion.matches ? 1 : Math.min(1, Math.max(0, (performance.now() - began) / 1600));
        const pos = playingDay ? engine.position() : null;
        Record.draw(canvas, {
          size, bands, label: dayLabel(day), reveal, arm: !!pos,
          phase: pos && !reducedMotion.matches ? loopPhase(pos) : null
        });
      }
    };
    painters.clear();
    painters.add(painter);
    const sweep = () => {
      if (!canvas.isConnected) return;
      painter.paint();
      if (performance.now() - began < 1700) requestAnimationFrame(sweep);
    };
    sweep();
    // Two turns of the new mix, once the ending chord has rung.
    stageTimers.push(setTimeout(() => {
      playingDay = { days: [day] };
      const bars = dayBars([day]);
      engine.play((i) => (i < 8 ? bars(i) : null), { onEnd: () => stopDay() });
      animate();
    }, 1600));
  }

  /* ---------- records archive ---------- */

  function viewRecords() {
    const now = Core.dayDate(todayKey());
    if (!ui.month) ui.month = { y: now.getFullYear(), m: now.getMonth() };
    const { y, m } = ui.month;
    const first = new Date(y, m, 1, 12);
    const lead = (first.getDay() + 6) % 7;
    const days = new Date(y, m + 1, 0).getDate();
    const step = (by) => {
      const d = new Date(y, m + by, 1, 12);
      ui.month = { y: d.getFullYear(), m: d.getMonth() };
      render();
    };
    const byDay = new Set(state.entries.map((e) => e.day));
    const since = [...byDay].sort()[0];
    const cells = [];
    for (let i = 0; i < lead; i++) cells.push(h('span'));
    for (let d = 1; d <= days; d++) {
      const key = Core.isoDay(new Date(y, m, d, 12));
      const cls = 'cell' + (key === todayKey() ? ' today-cell' : '');
      if (byDay.has(key)) {
        const canvas = h('canvas', { 'aria-hidden': 'true' });
        cells.push(h('button', { type: 'button', class: cls, 'aria-label': `${longDay(key)}: ${pieces(entriesOf(key).length)}`, onclick: () => openDay(key) }, canvas, String(d)));
        queueMicrotask(() => Record.draw(canvas, { size: 40, bands: Composer.recordBands(songFor(key), entriesOf(key)), phase: null }));
      } else {
        const rest = since && key > since && key < todayKey();
        cells.push(h('span', { class: cls }, h('span', { class: rest ? 'rest' : 'blank' }), String(d)));
      }
    }
    const weekAgo = Core.dayDate(todayKey());
    weekAgo.setDate(weekAgo.getDate() - 6);
    const week = [...byDay].filter((k) => k >= Core.isoDay(weekAgo) && k <= todayKey()).sort();
    return h('section', null,
      h('div', { class: 'month' },
        h('button', { type: 'button', 'aria-label': 'Vorheriger Monat', onclick: () => step(-1) }, '‹'),
        h('h2', null, `${MONTHS[m]} ${y}`),
        h('button', { type: 'button', 'aria-label': 'Nächster Monat', onclick: () => step(1) }, '›')),
      h('div', { class: 'grid' }, ['Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa', 'So'].map((d) => h('b', null, d)), cells),
      h('div', { class: 'stack', style: 'margin-top:22px' },
        week.length > 1 ? h('button', { type: 'button', class: 'btn', 'data-play': 'week', onclick: () => (playingDay ? stopDay() : playDays(week, 4)) }, playLabel('week')) : null,
        h('p', { class: 'dim small' }, byDay.size
          ? 'Jeder Tag mit mindestens einem Stück ist eine Platte. Ein Strich ist eine Pause, und Pausen gehören zur Musik.'
          : 'Noch keine Platte. Die erste entsteht, sobald du etwas anzählst.')));
  }

  function openDay(day) {
    openSheet(longDay(day), () => {
      const list = entriesOf(day);
      if (!list.length) return h('p', { class: 'dim' }, 'Dieser Tag ist jetzt leer.');
      const size = recordSize(300);
      const canvas = h('canvas', { class: 'record', 'aria-hidden': 'true' });
      queueMicrotask(() => dayRecord(canvas, day, size));
      const song = songFor(day);
      const hasGuitar = list.some((e) => e.cat === 'make');
      return [
        canvas,
        h('div', { class: 'row row-center' },
          h('button', { type: 'button', class: 'btn', 'data-play': 'day', onclick: () => (playingDay ? stopDay() : playDays([day])) }, playLabel('day')),
          h('button', { type: 'button', class: 'btn', onclick: (e) => exportDay(day, e.currentTarget) }, 'Als MP3 speichern')),
        h('ul', { class: 'plain' }, list.map((e) => entryRow(e, day))),
        h('details', null, h('summary', null, 'Das Riff dieses Tages für deine Gitarre'),
          h('p', { class: 'dim small' }, `E-Standard, ${song.bpm} BPM, PM = mit dem Handballen abdämpfen.${hasGuitar ? '' : ' In der Aufnahme hörst du die Gitarre erst, wenn ein Stück aus „Schaffen“ dabei ist.'}`),
          h('div', { class: 'stack' }, Composer.tabFor(song).map((b) => h('div', null,
            b.times > 1 ? h('p', { class: 'dim small' }, `${b.times} Takte`) : null,
            h('pre', { class: 'tab' }, b.text)))))
      ];
    });
  }

  function entryRow(e, day) {
    const bits = [new Date(e.start).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' }), durationText(e.seconds)];
    if (e.predicted !== null && e.actual !== null) bits.push(`geschätzt ${e.predicted}, wirklich ${e.actual}`);
    else if (e.actual !== null) bits.push(`${e.actual} von 10`);
    return h('li', { class: 'item' },
      h('span', { class: 'ink', style: `background:${Core.CATS[e.cat].ink}` }),
      h('span', { class: 'item-main' }, e.name, h('span', null, bits.join(' · '))),
      h('button', {
        type: 'button', class: 'link', 'aria-label': `Eintrag „${e.name}“ löschen`,
        onclick: () => {
          stopDay();
          state.entries = state.entries.filter((x) => x.id !== e.id);
          forget(e.id);
          save();
          refreshSheet();
          render();
          toast('Eintrag gelöscht.', 'Zurückholen', () => { state.entries.push(e); recall(e.id); save(); refreshSheet(); render(); });
        }
      }, 'Löschen'));
  }

  async function exportDay(day, button) {
    const label = button.textContent;
    button.disabled = true;
    button.textContent = 'Wird gerechnet …';
    try {
      const bars = dayBars([day]);
      const audio = await Audio_.render((i) => (i < 8 ? bars(i) : null), 44100);
      await saveFile(`auftakt-${day}.mp3`, await Audio_.toMp3(audio));
    } catch (err) {
      console.error(err);
      toast('Die MP3 konnte nicht erzeugt werden.');
    }
    button.disabled = false;
    button.textContent = label;
  }

  /* Inside claude.ai only the downloads capability may save; elsewhere a normal link does. */
  async function saveFile(filename, blob) {
    if (window.claude && window.claude.use) {
      const downloads = await Promise.race([window.claude.use('downloads'), new Promise((r) => setTimeout(() => r(null), 5000))]).catch(() => null);
      if (!downloads) return toast('Speichern geht in dieser Ansicht nicht. Öffne die Seite im Browser.');
      try {
        await downloads.save({ filename, data: blob });
        toast('Gespeichert.');
      } catch (err) {
        const code = err && err.code;
        toast(code === 'declined' ? 'Nicht gespeichert.'
          : code === 'rate_limited' ? 'Gerade zu viele Speicherungen. Versuch es gleich noch einmal.'
            : 'Speichern geht in dieser Ansicht nicht. Öffne die Seite im Browser.');
      }
      return;
    }
    const url = URL.createObjectURL(blob);
    const a = h('a', { href: url, download: filename });
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10000);
  }

  /* ---------- guess versus reality ---------- */

  function viewCompare() {
    const r = Core.insights(state.entries);
    const text = Core.insightText(r);
    return h('section', null,
      h('div', { class: 'lead' }, h('h1', null, text.title), h('p', null, text.body)),
      r.n ? scatter(r.pairs) : null,
      r.n ? h('h3', null, 'Pro Stück') : null,
      r.byActivity.map(pairRow),
      r.n ? h('p', { class: 'dim small', style: 'margin-top:18px' }, 'Das sind deine eigenen Einschätzungen, kein Messgerät. „Besser als gedacht“ beweist nicht, dass allein die Aktivität der Grund war.') : null);
  }

  function scatter(pairs) {
    const at = (v) => 34 + v * 26;
    const up = (v) => 294 - v * 26;
    const counts = new Map();
    for (const p of pairs) counts.set(`${p.predicted},${p.actual}`, (counts.get(`${p.predicted},${p.actual}`) || 0) + 1);
    const root = svg('svg', { class: 'scatter', viewBox: '0 0 310 330', role: 'img', 'aria-label': 'Jeder Punkt ist ein Vergleich. Über der Linie war es besser als geschätzt.' });
    for (const v of [0, 5, 10]) {
      root.append(svg('line', { x1: at(v), x2: at(v), y1: up(0), y2: up(10), stroke: 'rgba(242,238,252,.1)' }));
      root.append(svg('line', { x1: at(0), x2: at(10), y1: up(v), y2: up(v), stroke: 'rgba(242,238,252,.1)' }));
      root.append(svg('text', { x: at(v), y: 309, 'text-anchor': 'middle' }, String(v)));
      root.append(svg('text', { x: 20, y: up(v) + 4, 'text-anchor': 'end' }, String(v)));
    }
    root.append(svg('line', { x1: at(0), y1: up(0), x2: at(10), y2: up(10), stroke: '#ffc94a', 'stroke-width': 2, 'stroke-dasharray': '5 5' }));
    root.append(svg('text', { x: at(0.2), y: up(9.4) }, 'besser als gedacht'));
    root.append(svg('text', { x: at(10), y: up(0.5), 'text-anchor': 'end' }, 'schlechter'));
    root.append(svg('text', { x: at(5), y: 327, 'text-anchor': 'middle' }, 'geschätzt (unten) gegen wirklich (links)'));
    for (const [key, n] of counts) {
      const [p, a] = key.split(',').map(Number);
      root.append(svg('circle', { cx: at(p), cy: up(a), r: Math.min(13, 4.5 + Math.sqrt(n - 1) * 3), fill: a > p ? '#55e0bd' : a < p ? '#ff7cc9' : '#f2eefc', 'fill-opacity': '.9' }));
    }
    return root;
  }

  function pairRow(g) {
    const x = (v) => 8 + v * 30;
    return h('div', { class: 'pair' },
      h('div', { class: 'pair-head' }, h('span', null, g.name), h('span', { class: 'dim' }, `${Core.fmt(g.predicted)} → ${Core.fmt(g.actual)} (${g.n}×)`)),
      svg('svg', { viewBox: '0 0 316 26', preserveAspectRatio: 'none', 'aria-hidden': 'true' },
        svg('line', { x1: x(0), x2: x(10), y1: 13, y2: 13, stroke: 'rgba(242,238,252,.16)', 'stroke-width': 2 }),
        svg('line', { x1: x(g.predicted), x2: x(g.actual), y1: 13, y2: 13, stroke: Core.CATS[g.cat].ink, 'stroke-width': 5 }),
        svg('circle', { cx: x(g.predicted), cy: 13, r: 6, fill: '#1d1850', stroke: '#f2eefc', 'stroke-width': 2 }),
        svg('circle', { cx: x(g.actual), cy: 13, r: 7, fill: Core.CATS[g.cat].ink })));
  }

  /* ---------- repertoire, anchors, data ---------- */

  function viewRepertoire() {
    return h('section', null,
      h('h1', null, 'Repertoire'),
      h('p', { class: 'dim' }, 'Was die App dir vorschlagen darf. Antippen zum Ändern.'),
      h('div', { class: 'row', style: 'margin-top:14px' }, h('button', { type: 'button', class: 'btn', onclick: () => editActivity(null) }, 'Eigenes Stück hinzufügen')),
      Object.entries(Core.CATS).map(([cat, info]) => h('div', { class: 'group' },
        h('h3', null, h('span', { class: 'ink', style: `background:${info.ink}` }), `${info.name} · ${info.instName}`),
        h('ul', { class: 'plain' }, state.activities.filter((a) => a.cat === cat).map(activityRow)))),
      anchorSection(),
      dataSection(),
      evidenceSection());
  }

  function activityRow(a) {
    return h('li', { class: a.on ? 'item' : 'item off' },
      h('button', { type: 'button', class: 'item-main', onclick: () => editActivity(a) }, a.name,
        h('span', null, `${a.minutes} Min. · ab Akku „${Core.ENERGY[a.energy]}“${a.small ? ` · kleiner: ${a.small}` : ''}`)),
      h('button', {
        type: 'button', class: 'toggle', 'aria-pressed': String(a.on), 'aria-label': `„${a.name}“ vorschlagen`,
        onclick: () => { a.on = !a.on; save(); render(); }
      }, a.on ? 'an' : 'aus'));
  }

  function editActivity(existing) {
    const draft = existing || { name: '', small: '', cat: 'joy', energy: 1, minutes: 5 };
    openSheet(existing ? 'Stück ändern' : 'Neues Stück', () => {
      const name = h('input', { id: 'f-name', type: 'text', maxlength: '120', value: draft.name, required: true });
      const small = h('input', { id: 'f-small', type: 'text', maxlength: '120', value: draft.small, placeholder: 'z. B. Nur die Schuhe anziehen' });
      const cat = h('select', { id: 'f-cat' }, Object.entries(Core.CATS).map(([k, c]) => h('option', { value: k }, `${c.name} (${c.instName})`)));
      cat.value = draft.cat;
      const energy = h('select', { id: 'f-energy' }, Core.ENERGY.map((n, i) => h('option', { value: String(i) }, `ab „${n}“`)));
      energy.value = String(draft.energy);
      const minutes = h('input', { id: 'f-minutes', type: 'number', min: '1', max: '600', value: String(draft.minutes), inputmode: 'numeric' });
      const submit = (ev) => {
        ev.preventDefault();
        if (!name.value.trim()) return name.focus();
        const next = {
          name: name.value.trim(), small: small.value.trim(), cat: cat.value, energy: Number(energy.value),
          minutes: Math.min(600, Math.max(1, Math.round(Number(minutes.value) || 5)))
        };
        const target = existing && activity(existing.id);
        if (target) Object.assign(target, next);
        else if (existing) {
          recall(existing.id);
          state.activities.push({ ...existing, ...next });
        } else state.activities.push({ id: Core.uid(), ...next, on: true });
        save();
        closeSheet();
        render();
      };
      return h('form', { class: 'stack', onsubmit: submit },
        h('label', { class: 'field' }, 'Was?', name),
        h('label', { class: 'field' }, 'Die kleinste Version davon', small),
        h('label', { class: 'field' }, 'Bereich und Instrument', cat),
        h('label', { class: 'field' }, 'Nötiger Akku', energy),
        h('label', { class: 'field' }, 'Minuten', minutes),
        h('button', { type: 'submit', class: 'btn btn-primary' }, 'Speichern'),
        existing ? h('button', {
          type: 'button', class: 'link',
          onclick: () => {
            const at = state.activities.findIndex((a) => a.id === existing.id);
            if (at < 0) return closeSheet();
            const [removed] = state.activities.splice(at, 1);
            forget(removed.id);
            save();
            closeSheet();
            render();
            toast('Stück entfernt. Deine alten Platten bleiben.', 'Zurückholen', () => { state.activities.splice(at, 0, removed); recall(removed.id); save(); render(); });
          }
        }, 'Stück entfernen') : null);
    });
  }

  function anchorSection() {
    const cue = h('input', { id: 'a-cue', type: 'text', maxlength: '120', placeholder: 'ich den ersten Kaffee gekocht habe', autocomplete: 'off' });
    const act = h('select', { id: 'a-act' }, state.activities.filter((a) => a.on).map((a) => h('option', { value: a.id }, a.name)));
    const time = h('input', { id: 'a-time', type: 'time', value: '09:00' });
    const add = (ev) => {
      ev.preventDefault();
      if (!cue.value.trim() || !act.value) return cue.focus();
      state.anchors.push({ id: Core.uid(), cue: cue.value.trim(), actId: act.value, time: time.value || '09:00' });
      cue.value = '';
      save();
      render();
    };
    return h('details', { open: state.anchors.length > 0 }, h('summary', null, 'Anker: Wenn …, dann …'),
      h('p', { class: 'dim' }, 'Häng ein Stück an etwas, das sowieso passiert. Dann muss nicht dein Wille den Zeitpunkt finden.'),
      h('ul', { class: 'plain' }, state.anchors.map((a) => {
        const target = activity(a.actId);
        const title = target ? target.name : 'entferntes Stück';
        return h('li', { class: 'stack', style: 'border-bottom:1px solid var(--line);padding:10px 0' },
          h('span', null, `Wenn ${a.cue}, dann: ${title} (${a.time})`),
          h('div', { class: 'row' },
            h('a', { class: 'link', href: Core.googleCalendarUrl(a, title, Date.now()), target: '_blank', rel: 'noopener' }, 'In Google Kalender'),
            h('button', { type: 'button', class: 'link', onclick: () => saveFile('auftakt-anker.ics', new Blob([Core.icsFor(a, title, Date.now())], { type: 'text/calendar' })) }, 'Kalenderdatei'),
            h('button', { type: 'button', class: 'link', onclick: () => { state.anchors = state.anchors.filter((x) => x.id !== a.id); forget(a.id); save(); render(); } }, 'Entfernen')));
      })),
      h('form', { class: 'stack', onsubmit: add, style: 'margin-top:12px' },
        h('label', { class: 'field' }, 'Wenn …', cue),
        h('label', { class: 'field' }, 'dann …', act),
        h('label', { class: 'field' }, 'Ungefähr um', time),
        h('button', { type: 'submit', class: 'btn' }, 'Anker setzen'),
        h('p', { class: 'dim small' }, '„In Google Kalender“ übergibt den Text des Ankers an Google. Die Kalenderdatei bleibt bei dir.')));
  }

  function dataSection() {
    const file = h('input', { type: 'file', accept: '.json,application/json', hidden: true });
    file.addEventListener('change', async () => {
      const chosen = file.files[0];
      file.value = '';
      if (!chosen) return;
      let next = null;
      try {
        next = Core.sanitize(JSON.parse(await chosen.text()));
      } catch (err) {
        next = null;
      }
      if (!next) return toast('Das ist keine Auftakt-Sicherung.');
      confirmSheet('Sicherung laden?', `Sie enthält ${next.entries.length} Einträge und ersetzt die ${state.entries.length}, die hier liegen.`, 'Ersetzen', () => {
        stopDay();
        next.settings.backup = state.settings.backup; // this device's choice, not the file's
        state = next;
        applySound();
        save();
        render();
        toast('Sicherung geladen.');
      });
    });
    const backup = state.settings.backup;
    const account = h('div', { class: 'stack' });
    cloudReady.then((collection) => {
      if (!collection) return;
      account.append(
        h('button', { type: 'button', class: 'btn', 'aria-pressed': String(backup), onclick: backup ? disableBackup : enableBackup }, backup ? 'Kopie im Claude-Konto: an' : 'Kopie im Claude-Konto: aus'),
        h('p', { class: 'dim small' }, backup
          ? 'Einträge, Bewertungen, Anker und geparkte Gedanken liegen auch auf Servern von Anthropic, in einem Bereich, den nur dein Konto lesen kann.'
          : 'Wenn du willst, liegt zusätzlich eine Kopie auf Servern von Anthropic, in einem Bereich, den nur dein Konto lesen kann. Sie übersteht gelöschte Browserdaten.'));
    });
    return h('details', null, h('summary', null, 'Deine Daten'),
      h('p', { class: 'dim' }, backup
        ? 'Alles liegt in diesem Browser und als Kopie in deinem Konto.'
        : 'Alles liegt nur in diesem Browser. Löschst du die Browserdaten, ist es weg, darum gibt es die Sicherung.'),
      account,
      h('div', { class: 'row' },
        h('button', { type: 'button', class: 'btn', onclick: () => saveFile(`auftakt-sicherung-${todayKey()}.json`, new Blob([JSON.stringify(state)], { type: 'application/json' })) }, 'Sicherung speichern'),
        h('button', { type: 'button', class: 'btn', onclick: () => file.click() }, 'Sicherung laden'),
        file),
      h('div', { class: 'row' }, h('button', {
        type: 'button', class: 'link',
        onclick: () => confirmSheet('Alles löschen?', `Alle Platten, Vergleiche, Anker und eigenen Stücke werden aus diesem Browser${hasAccount ? ' und aus einer Kopie im Konto' : ''} gelöscht. Das lässt sich nicht rückgängig machen.`, 'Endgültig löschen', () => {
          stopDay();
          eraseBackup();
          state = Core.createState();
          applySound();
          try {
            localStorage.removeItem(KEY + '.unreadable');
          } catch (err) { /* storage is off */ }
          notice = '';
          save();
          render();
        })
      }, 'Alles löschen')));
  }

  function evidenceSection() {
    const link = (href, text) => h('a', { href, target: '_blank', rel: 'noopener' }, text);
    return h('details', null, h('summary', null, 'Was davon belegt ist'),
      h('p', null, 'Kleine Aktivitäten planen und tun, auch ohne Lust (Verhaltensaktivierung), ist bei Depression gut untersucht, allerdings meist mit therapeutischer Begleitung. Eine App ersetzt keine Therapie. ',
        link('https://www.cochrane.org/CD013305/DEPRESSN_behavioural-activation-therapy-depression-adults', 'Cochrane-Übersicht 2020')),
      h('p', null, 'Depression geht im Schnitt mit niedrigerer Vorfreude einher. Ob die Vorhersage dabei auch falsch ist, haben Studien unterschiedlich beantwortet. Darum zeigt dir die App nur deine eigenen Zahlen, in beide Richtungen.'),
      h('p', null, '„Wenn X, dann Y“-Pläne helfen im Allgemeinen beim Anfangen (Gollwitzer und Sheeran, 2006).'),
      h('p', null, 'Der Einzähler, die Musik und die Platte sind eine Designidee. Dafür gibt es keine Studie.'));
  }

  /* ---------- help ---------- */

  function openHelp() {
    const message = 'Mir geht es gerade nicht gut. Kannst du dich kurz melden?';
    openSheet('Hilfe', () => [
      h('p', null, 'Wenn du dir selbst nicht mehr traust oder in Gefahr bist, warte nicht und ruf an.'),
      h('div', null, h('a', { class: 'number', href: 'tel:112' }, '112'), h('p', { class: 'dim small' }, 'Notruf, bei akuter Gefahr')),
      h('div', null, h('a', { class: 'number', href: 'tel:08001110111' }, '0800 111 0 111'), h('p', { class: 'dim small' }, 'TelefonSeelsorge, kostenlos und anonym, rund um die Uhr. Auch 0800 111 0 222 oder 116 123.')),
      h('div', null, h('a', { class: 'number', href: 'tel:116117' }, '116 117'), h('p', { class: 'dim small' }, 'Ärztlicher Bereitschaftsdienst, wenn es dringend, aber kein Notfall ist')),
      h('p', null, 'Jemandem zu schreiben ist schwer, wenn man die Worte suchen muss. Hier sind welche:'),
      h('p', { class: 'dim' }, `„${message}“`),
      h('button', {
        type: 'button', class: 'btn',
        onclick: () => navigator.clipboard.writeText(message).then(() => toast('Kopiert.'), () => toast('Kopieren geht hier nicht. Markiere den Text von Hand.'))
      }, 'Nachricht kopieren')
    ]);
  }

  /* ---------- sheet ---------- */

  let sheetBody = null;

  function refreshSheet() {
    const dialog = $('#sheet');
    if (!dialog.open || !sheetBody) return;
    const { title, build } = sheetBody;
    document.body.append($('#toast'));
    dialog.replaceChildren(h('div', { class: 'sheet-inner' },
      h('div', { class: 'sheet-head' }, h('h2', null, title), h('button', { type: 'button', class: 'head-btn', onclick: closeSheet }, 'Schließen')),
      build()));
  }

  function openSheet(title, build) {
    sheetBody = { title, build };
    const dialog = $('#sheet');
    dialog.setAttribute('aria-label', title);
    if (!dialog.open) dialog.showModal();
    refreshSheet();
    dialog.scrollTop = 0;
  }

  function closeSheet() {
    const dialog = $('#sheet');
    if (dialog.open) dialog.close();
  }

  function confirmSheet(title, text, yes, run, no) {
    openSheet(title, () => [
      h('p', null, text),
      h('button', { type: 'button', class: 'btn btn-primary', onclick: () => { closeSheet(); run(); } }, yes),
      h('button', { type: 'button', class: 'btn', onclick: closeSheet }, no || 'Abbrechen')
    ]);
  }

  /* ---------- routing ---------- */

  const builders = { heute: viewToday, platten: viewRecords, abgleich: viewCompare, repertoire: viewRepertoire };

  const focusKey = (el) => el.dataset.key || el.id || el.getAttribute('aria-label') || el.textContent;

  function render() {
    if (!$('#stage').hidden) return;
    const view = $('#view');
    const openDetails = [...document.querySelectorAll('#view details')].map((d) => d.open);
    const sameView = view.dataset.view === ui.view;
    const typed = sameView ? [...view.querySelectorAll('input[id], select[id]')].map((el) => [el.id, el.value]) : [];
    const focused = sameView && view.contains(document.activeElement) ? focusKey(document.activeElement) : null;
    painters.forEach((p) => { if (!$('#sheet').contains(p.canvas)) painters.delete(p); });
    $('#view').replaceChildren(builders[ui.view]());
    $('#view').dataset.view = ui.view;
    if (sameView) document.querySelectorAll('#view details').forEach((d, i) => (d.open = openDetails[i] || d.open));
    for (const [id, value] of typed) {
      const el = document.getElementById(id);
      if (el && value && (el.tagName !== 'SELECT' || [...el.options].some((o) => o.value === value))) el.value = value;
    }
    if (focused) {
      const again = [...view.querySelectorAll('button, a, input, select, summary')].find((el) => focusKey(el) === focused);
      if (again) again.focus({ preventScroll: true });
    }
    for (const a of document.querySelectorAll('.tabs a')) {
      if (a.hash === '#' + ui.view) a.setAttribute('aria-current', 'page');
      else a.removeAttribute('aria-current');
    }
    showNotice();
    if (playingDay) animate();
  }

  function route() {
    const wanted = location.hash.slice(1);
    const next = VIEWS.includes(wanted) ? wanted : 'heute';
    if (next !== ui.view) {
      stopDay();
      closeSheet();
      ui.view = next;
      window.scrollTo(0, 0);
    }
    render();
  }

  /* ---------- start ---------- */

  $('#sound').setAttribute('data-sound', '');
  $('#sound').addEventListener('click', toggleSound);
  $('#help').addEventListener('click', openHelp);
  $('#sheet').addEventListener('close', () => { sheetBody = null; document.body.append($('#toast')); stopDay(); });
  $('#sheet').addEventListener('click', (e) => { if (e.target === e.currentTarget) closeSheet(); });
  window.addEventListener('hashchange', route);
  window.addEventListener('storage', (e) => {
    if (e.key !== KEY) return;
    const mine = $('#stage').hidden ? null : state.active;
    state = load();
    applySound();
    if (mine) {
      // the other tab may have entered this very session already
      if (state.entries.some((x) => x.start === mine.startedAt)) return closeStage();
      state.active = mine;
    }
    render();
  });
  let resizeTimer = null;
  let lastWidth = window.innerWidth;
  window.addEventListener('resize', () => {
    // The on-screen keyboard only changes the height; redrawing then would steal the focus.
    if (window.innerWidth === lastWidth) return;
    lastWidth = window.innerWidth;
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(render, 150);
  });
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      if (state.settings.backup) pushNow();
      return;
    }
    if ($('#park') && state.active) keepAwake();
    if (engine.isPlaying()) {
      engine.unlock();
      animate();
    } else if ($('#stage').hidden) render();
  });

  function start(kept) {
    parkDraft = (kept && kept.park) || '';
    engine.setMuted(!state.settings.sound);
    paintSound();
    route();
    if (state.settings.backup) pushNow();
    if (!state.active) return;
    // A session survived closing the app.
    if (state.active.endedAt) showRating();
    else if (Core.isStale(state.active, Date.now())) {
      Core.endSession(state, false, state.active.startedAt + state.active.minutes * 60000);
      save();
      showRating(true);
    } else showSession(false);
  }

  const hot = window.claude && window.claude.hot;
  if (hot && hot.snapshot) hot.snapshot(() => ({ park: $('#park') ? $('#park').value : '' }));
  if (hot && hot.ready) hot.ready(start);
  else start(hot && hot.data);
})();
