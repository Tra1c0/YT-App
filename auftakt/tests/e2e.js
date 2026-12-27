/* Walks the whole app in a phone-sized Chromium with real taps. Needs app/ served first:
   python3 -m http.server 8765 --directory auftakt/app
   AUFTAKT_URL and AUFTAKT_SHOTS override the address and the screenshot folder. */
'use strict';
const { chromium, devices } = require('playwright');
const assert = require('assert');
const fs = require('fs');
const path = require('path');
const URL_ = process.env.AUFTAKT_URL || 'http://127.0.0.1:8765/';
const S = (process.env.AUFTAKT_SHOTS || fs.mkdtempSync(path.join(require('os').tmpdir(), 'auftakt-'))) + '/';
(async () => {
  const browser = await chromium.launch({ args: ['--autoplay-policy=user-gesture-required'] });
  const ctx = await browser.newContext({ ...devices['Pixel 7'], locale: 'de-DE', acceptDownloads: true });
  const page = await ctx.newPage();
  const errors = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') errors.push(m.text()); });
  page.on('pageerror', (e) => errors.push('PAGEERROR ' + e.message));
  await page.goto(URL_);
  await page.evaluate(() => document.fonts.ready);
  await page.waitForTimeout(400);
  await page.screenshot({ path: S + '01-first.png' });

  // energy, smaller, swap
  await page.getByRole('button', { name: 'Wenig' }).tap();
  const first = await page.locator('.proposal h1').textContent();
  await page.getByRole('button', { name: 'Kleiner' }).tap();
  const small = await page.locator('.proposal h1').textContent();
  await page.getByRole('button', { name: 'Anderes' }).tap();
  const other = await page.locator('.proposal h1').textContent();
  assert(first !== small && small !== other, 'smaller and other change the proposal');

  // count-in with guess 3
  await page.locator('.fret button', { hasText: /^3$/ }).tap();
  await page.waitForTimeout(1900);
  await page.screenshot({ path: S + '02-count.png' });
  await page.waitForSelector('.time', { timeout: 8000 });
  await page.waitForTimeout(2500);
  await page.screenshot({ path: S + '03-session.png' });
  assert.strictEqual(await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).active.predicted), 3);
  await page.locator('#park').fill('Rechnung bezahlen');
  await page.getByRole('button', { name: 'Parken' }).tap();

  // app closed mid session: it must come back
  await page.reload();
  await page.waitForSelector('text=Musik weiterspielen');
  await page.getByRole('button', { name: 'Musik weiterspielen' }).tap();
  await page.waitForTimeout(800);
  await page.getByRole('button', { name: 'Fertig' }).tap();
  await page.waitForSelector('text=Und wie war es wirklich?');
  await page.screenshot({ path: S + '04-rate.png' });
  assert(!(await page.locator('#stage').textContent()).includes('Geschätzt'), 'guess visible during rating');
  await page.locator('#stage .fret button', { hasText: /^7$/ }).tap();
  await page.waitForSelector('text=Geschätzt 3. Wirklich 7.');
  await page.waitForTimeout(4200);
  await page.screenshot({ path: S + '05-reveal.png' });
  await page.getByRole('button', { name: 'Weiter' }).tap();
  await page.waitForTimeout(300);

  // four more rounds in different areas via "Selbst wählen"
  const picks = [['Aufstehen und strecken', 2, 6], ['Ein Glas Wasser trinken', 4, 5], ['Ein Riff üben', 3, 9], ['Jemandem schreiben', 2, 7]];
  for (const [name, guess, real] of picks) {
    await page.getByRole('button', { name: 'Selbst wählen' }).tap();
    await page.locator('#sheet .item-main', { hasText: name }).tap();
    await page.locator('.proposal .fret button', { hasText: new RegExp('^' + guess + '$') }).tap();
    await page.waitForSelector('.time', { timeout: 9000 });
    await page.waitForTimeout(400);
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await page.locator('#stage .fret button', { hasText: new RegExp('^' + real + '$') }).tap();
    await page.getByRole('button', { name: 'Weiter' }).tap();
  }
  await page.waitForTimeout(400);
  await page.screenshot({ path: S + '06-home-full.png' });
  await page.screenshot({ path: S + '06b-home-fullpage.png', fullPage: true });

  // play today's record
  await page.locator('.record-btn').tap();
  await page.waitForTimeout(3300);
  await page.screenshot({ path: S + '07-playing.png' });
  await page.locator('.record-btn').tap();

  await page.locator('.tabs a', { hasText: 'Platten' }).tap();
  await page.waitForTimeout(300);
  await page.screenshot({ path: S + '08-records.png' });
  await page.locator('button.cell').first().tap();
  await page.waitForTimeout(500);
  await page.screenshot({ path: S + '09-day.png' });
  await page.locator('#sheet summary').tap();
  await page.locator('#sheet pre.tab').first().scrollIntoViewIfNeeded();
  await page.screenshot({ path: S + '10-tab.png' });
  const [dl] = await Promise.all([page.waitForEvent('download', { timeout: 60000 }), page.getByRole('button', { name: 'Als MP3 speichern' }).tap()]);
  await dl.saveAs(S + 'day.mp3');
  assert(/^auftakt-.*\.mp3$/.test(dl.suggestedFilename()) && fs.statSync(S + 'day.mp3').size > 100000, 'mp3');
  // delete and undo
  const before = await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).entries.length);
  await page.getByRole('button', { name: /Eintrag „.*löschen/ }).first().tap();
  await page.getByRole('button', { name: 'Zurückholen' }).tap();
  const after = await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).entries.length);
  assert.strictEqual(after, before, 'undo delete');
  await page.getByRole('button', { name: 'Schließen' }).tap();

  await page.locator('.tabs a', { hasText: 'Abgleich' }).tap();
  await page.waitForTimeout(300);
  await page.screenshot({ path: S + '11-compare.png', fullPage: true });

  await page.locator('.tabs a', { hasText: 'Repertoire' }).tap();
  await page.screenshot({ path: S + '12-repertoire.png' });
  await page.getByRole('button', { name: 'Eigenes Stück hinzufügen' }).tap();
  await page.locator('#f-name').fill('Gesang: <b>Warm-up</b> & Skalen');
  await page.getByRole('button', { name: 'Speichern' }).tap();
  assert(await page.locator('.item-main', { hasText: '<b>Warm-up</b>' }).count() === 1, 'markup in names stays text');
  await page.locator('summary', { hasText: 'Anker' }).tap();
  await page.locator('#a-cue').fill('der Kaffee durchläuft');
  await page.getByRole('button', { name: 'Anker setzen' }).tap();
  await page.screenshot({ path: S + '13-anchor.png' });
  const [ics] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'Kalenderdatei' }).tap()]);
  assert.strictEqual(ics.suggestedFilename(), 'auftakt-anker.ics');
  await page.locator('summary', { hasText: 'Deine Daten' }).tap();
  const [backup] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'Sicherung speichern' }).tap()]);
  await backup.saveAs(S + 'backup.json');
  await page.getByRole('button', { name: 'Alles löschen' }).tap();
  await page.getByRole('button', { name: 'Endgültig löschen' }).tap();
  assert.strictEqual(await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).entries.length), 0);
  await page.locator('summary', { hasText: 'Deine Daten' }).evaluate((s) => (s.parentElement.open = true));
  await page.locator('input[type=file]').setInputFiles(S + 'backup.json');
  await page.getByRole('button', { name: 'Ersetzen' }).tap();
  assert.strictEqual(await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).entries.length), before, 'restore');

  await page.getByRole('button', { name: 'Hilfe', exact: true }).tap();
  await page.screenshot({ path: S + '14-help.png' });
  await page.getByRole('button', { name: 'Schließen' }).tap();

  // count-in can be stopped without a trace
  await page.locator('.tabs a', { hasText: 'Heute' }).tap();
  await page.getByRole('button', { name: 'Ohne Schätzung anzählen' }).tap();
  await page.getByRole('button', { name: 'Stopp', exact: true }).tap();
  await page.waitForTimeout(4500);
  assert.strictEqual(await page.evaluate(() => JSON.parse(localStorage['auftakt.v1']).active), null);
  assert(await page.locator('#stage').isHidden());

  assert.deepStrictEqual(errors, []);
  console.log('ok, screenshots in ' + S);
  await browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
