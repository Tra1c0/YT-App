/* Regressions, one check per defect once found, with real taps.
   Needs the server from the README: node auftakt/tests/regress.js */
const { chromium } = require('playwright');
const assert = require('assert');
const URL_ = (process.env.AUFTAKT_URL || 'http://127.0.0.1:8765').replace(/\/$/, '') + '/';
const results = [];
(async () => {
  const browser = await chromium.launch();
  async function fresh(viewport = { width: 412, height: 800 }, init) {
    const context = await browser.newContext({ viewport, hasTouch: true, isMobile: true, locale: 'de-DE' });
    if (init) await context.addInitScript(init);
    const page = await context.newPage();
    page.errors = [];
    page.on('pageerror', (e) => page.errors.push(e.message));
    await page.goto(URL_);
    return { context, page };
  }
  const st = (p) => p.evaluate(() => JSON.parse(localStorage.getItem('auftakt.v1') || 'null'));
  const wait = (p, ms) => p.waitForTimeout(ms);
  const stageOpen = (p) => p.evaluate(() => !document.querySelector('#stage').hidden);
  const center = async (loc) => { const b = await loc.boundingBox(); return [b.x + b.width / 2, b.y + b.height / 2]; };
  const doubleTap = async (p, loc) => { const [x, y] = await center(loc); await p.touchscreen.tap(x, y); await wait(p, 110); await p.touchscreen.tap(x, y); };
  const count = async (p) => { await p.getByRole('button', { name: 'Ohne Schätzung anzählen' }).tap(); await p.waitForSelector('.time', { timeout: 10000 }); await wait(p, 500); };
  const check = async (name, fn) => {
    try { await fn(); results.push('ok   ' + name); } catch (e) { results.push('FAIL ' + name + ': ' + e.message.split('\n')[0]); }
  };

  for (const vp of [{ width: 412, height: 915 }, { width: 412, height: 800 }, { width: 360, height: 740 }, { width: 360, height: 660 }]) {
    await check(`1 double taps ${vp.width}x${vp.height}`, async () => {
      const { context, page } = await fresh(vp);
      await doubleTap(page, page.locator('.fret button', { hasText: /^5$/ }));
      await page.waitForSelector('.time', { timeout: 10000 });
      await wait(page, 500);
      await doubleTap(page, page.getByRole('button', { name: 'Fertig' }));
      await wait(page, 600);
      assert((await st(page)).active, 'session still waits for its rating');
      await doubleTap(page, page.locator('#stage .fret button', { hasText: /^7$/ }));
      await wait(page, 900);
      assert.strictEqual((await st(page)).entries.length, 1);
      await doubleTap(page, page.getByRole('button', { name: 'Weiter' }));
      await wait(page, 600);
      assert.strictEqual(await stageOpen(page), false, 'no new count-in');
      assert.strictEqual((await st(page)).active, null);
      await context.close();
    });
  }

  await check('2 undo offer is gone once another count-in runs', async () => {
    const { context, page } = await fresh();
    await count(page);
    await page.getByRole('button', { name: 'War ein Versehen, verwerfen' }).tap();
    await wait(page, 600);
    await page.getByRole('button', { name: 'Ohne Schätzung anzählen' }).tap();
    await wait(page, 200);
    assert.strictEqual(await page.locator('#toast').isVisible(), false);
    await context.close();
  });

  await check('3 undo after "Nicht eintragen" returns to the rating', async () => {
    const { context, page } = await fresh();
    await count(page);
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await wait(page, 600);
    await page.getByRole('button', { name: 'Nicht eintragen' }).tap();
    await wait(page, 600);
    await page.getByRole('button', { name: 'Zurückholen' }).tap();
    await wait(page, 600);
    assert.strictEqual(await page.locator('.time').count(), 0, 'no running clock');
    assert(await page.locator('#stage .fret').isVisible());
    await context.close();
  });

  await check('4 two tabs keep each other\'s data, a deleted item cannot take another with it', async () => {
    const { context, page } = await fresh();
    await count(page); // tab A is mid-session
    const other = await context.newPage();
    await other.goto(URL_ + '#repertoire');
    await wait(other, 900);
    if (await stageOpen(other)) await other.evaluate(() => (location.reload(), 0));
    await wait(other, 900);
    await other.evaluate(() => {
      const s = JSON.parse(localStorage['auftakt.v1']);
      s.activities.push({ id: 'neu', name: 'Von Tab B', small: '', cat: 'joy', energy: 1, minutes: 5, on: true });
      localStorage['auftakt.v1'] = JSON.stringify(s);
    });
    await wait(page, 300);
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await wait(page, 600);
    await page.getByRole('button', { name: 'Ohne Bewertung eintragen' }).tap();
    const s = await st(page);
    assert(s.activities.some((a) => a.id === 'neu'), 'tab B\'s activity survived');
    assert.strictEqual(s.entries.length, 1);
    await context.close();
    const t = await fresh();
    await t.page.goto(URL_ + '#repertoire');
    await t.page.locator('.item-main', { hasText: 'Duschen' }).tap();
    await t.page.evaluate(() => {
      const s = JSON.parse(localStorage['auftakt.v1'] || 'null') || AuftaktCore.createState();
      s.activities = s.activities.filter((a) => a.id !== 'duschen');
      localStorage['auftakt.v1'] = JSON.stringify(s);
      window.dispatchEvent(new StorageEvent('storage', { key: 'auftakt.v1' }));
    });
    await t.page.getByRole('button', { name: 'Stück entfernen' }).tap();
    await wait(t.page, 200);
    assert.strictEqual((await st(t.page)).activities.length, 19, 'only the one that was already gone');
    await t.context.close();
  });

  await check('5 energy stays with the session', async () => {
    const { context, page } = await fresh();
    await page.getByRole('button', { name: 'Voll' }).tap();
    await count(page);
    assert.strictEqual((await st(page)).active.energy, 3);
    await page.evaluate(() => { const s = JSON.parse(localStorage['auftakt.v1']); s.energy = { day: '', value: 0 }; localStorage['auftakt.v1'] = JSON.stringify(s); });
    await page.reload();
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await wait(page, 600);
    await page.getByRole('button', { name: 'Ohne Bewertung eintragen' }).tap();
    assert.strictEqual((await st(page)).entries[0].energy, 3);
    await context.close();
  });

  await check('6 sound switch tells the truth after delete-all and import', async () => {
    const { context, page } = await fresh();
    await page.locator('#sound').tap();
    await page.goto(URL_ + '#repertoire');
    await page.locator('summary', { hasText: 'Deine Daten' }).tap();
    await page.getByRole('button', { name: 'Alles löschen' }).tap();
    await page.getByRole('button', { name: 'Endgültig löschen' }).tap();
    await wait(page, 200);
    assert.strictEqual(await page.locator('#sound').innerText(), 'Ton an');
    const file = await page.evaluate(() => { const s = AuftaktCore.createState(); s.settings.sound = false; return JSON.stringify(s); });
    await page.locator('input[type=file]').setInputFiles({ name: 's.json', mimeType: 'application/json', buffer: Buffer.from(file) });
    await page.getByRole('button', { name: 'Ersetzen' }).tap();
    await wait(page, 200);
    assert.strictEqual(await page.locator('#sound').innerText(), 'Ton aus');
    await context.close();
  });

  await check('7 wake lock is asked for again after an app switch', async () => {
    const { context, page } = await fresh(undefined, () => {
      window.locks = 0;
      Object.defineProperty(navigator, 'wakeLock', { value: { request: async () => (window.locks++, { release: async () => {} }) } });
    });
    await count(page);
    const before = await page.evaluate(() => window.locks);
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await wait(page, 100);
    assert.strictEqual(await page.evaluate(() => window.locks), before + 1);
    await context.close();
  });

  await check('8 typed text survives a redraw and ending a session', async () => {
    const { context, page } = await fresh();
    await page.goto(URL_ + '#repertoire');
    await page.locator('summary', { hasText: 'Anker' }).tap();
    await page.locator('#a-cue').fill('ich Zähne geputzt habe');
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await page.setViewportSize({ width: 800, height: 412 });
    await wait(page, 400);
    assert.strictEqual(await page.locator('#a-cue').inputValue(), 'ich Zähne geputzt habe');
    await page.getByRole('button', { name: 'Anker setzen' }).tap();
    assert.strictEqual(await page.locator('#a-cue').inputValue(), '', 'cleared after adding');
    await page.setViewportSize({ width: 412, height: 800 });
    await page.goto(URL_ + '#heute');
    await count(page);
    await page.locator('#park').fill('Vermieter anrufen');
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await wait(page, 300);
    assert.deepStrictEqual((await st(page)).parked.map((p) => p.text), ['Vermieter anrufen']);
    await context.close();
  });

  await check('9 the message covers no main control', async () => {
    for (const vp of [{ width: 412, height: 800 }, { width: 360, height: 640 }]) {
      const { context, page } = await fresh(vp);
      await count(page);
      await page.getByRole('button', { name: 'War ein Versehen, verwerfen' }).tap();
      await wait(page, 600);
      const box = await page.locator('#toast').boundingBox();
      for (const sel of ['.fret', '.swap', '.tabs']) {
        const other = await page.locator(sel).first().boundingBox();
        assert(box.y + box.height <= other.y || other.y + other.height <= box.y, `${sel} at ${vp.height}`);
      }
      await context.close();
    }
  });

  await check('10 focus moves with the screen and stays on a redraw', async () => {
    const { context, page } = await fresh();
    await page.getByRole('button', { name: 'Anderes' }).focus();
    await page.keyboard.press('Enter');
    assert.strictEqual(await page.evaluate(() => document.activeElement.textContent), 'Anderes');
    await page.getByRole('button', { name: 'Ohne Schätzung anzählen' }).tap();
    assert.strictEqual(await page.evaluate(() => document.activeElement.tagName), 'H2');
    await context.close();
  });

  await check('11-14 labels and sentences', async () => {
    const { context, page } = await fresh();
    await page.evaluate(() => {
      const s = AuftaktCore.createState();
      s.activities.forEach((a) => (a.on = false));
      localStorage['auftakt.v1'] = JSON.stringify(s);
    });
    await page.reload();
    assert(await page.getByText('Alles ist ausgeschaltet').isVisible());
    await page.evaluate(() => {
      const s = AuftaktCore.createState();
      const d = new Date();
      for (const back of [0, 1]) {
        const day = new Date(d.getTime() - back * 86400000);
        s.entries.push({ id: 'e' + back, actId: 'song', name: 'Lied', cat: 'joy', day: AuftaktCore.dayKey(day.getTime()), start: day.getTime(), seconds: 60, predicted: 3, actual: 5, energy: 1 });
      }
      localStorage['auftakt.v1'] = JSON.stringify(s);
    });
    await page.goto(URL_ + '#platten');
    await page.reload();
    const week = page.locator('[data-play="week"]');
    await week.tap();
    assert.strictEqual(await week.innerText(), 'Stopp');
    await week.tap();
    assert.strictEqual(await week.innerText(), 'Die letzten sieben Tage am Stück');
    await page.goto(URL_ + '#heute');
    await page.locator('.fret button', { hasText: /^4$/ }).tap();
    await page.waitForSelector('.time', { timeout: 10000 });
    await wait(page, 500);
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await wait(page, 600);
    await page.locator('#stage .fret button', { hasText: /^5$/ }).tap();
    await page.getByRole('button', { name: 'Weiter' }).waitFor();
    const text = await page.locator('#stage').innerText();
    assert(text.includes('1 Punkt besser als gedacht.'), text);
    assert(text.includes('Jetzt in deinem Stück von heute:'), text);
    await context.close();
  });

  await check('13 a throttled save says to try again', async () => {
    const { context, page } = await fresh(undefined, () => {
      window.claude = { use: async (n) => (n === 'downloads' ? { save: async () => { throw Object.assign(new Error('x'), { code: 'rate_limited' }); } } : null) };
    });
    await page.goto(URL_ + '#repertoire');
    await page.locator('summary', { hasText: 'Deine Daten' }).tap();
    await page.getByRole('button', { name: 'Sicherung speichern' }).tap();
    await page.getByText('Versuch es gleich noch einmal.').waitFor({ timeout: 3000 });
    await context.close();
  });

  console.log(results.join('\n'));
  await browser.close();
  process.exit(results.some((r) => r.startsWith('FAIL')) ? 1 : 0);
})();
