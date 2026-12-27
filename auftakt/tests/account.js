/* The page as it runs inside claude.ai, with a stand-in for db, user and downloads.
   Needs the server from the README: node auftakt/tests/account.js */
const { chromium, devices } = require('playwright');
const assert = require('assert');
(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'], locale: 'de-DE' });
  await ctx.addInitScript(() => {
    const load = () => new Map(JSON.parse(sessionStorage.getItem('fakedb') || '[]'));
    const keep = (m) => sessionStorage.setItem('fakedb', JSON.stringify([...m]));
    window.saved = [];
    const col = {
      get: async () => ({ docs: [...load()].map(([id, b]) => ({ id, data: () => Object.freeze(b) })), metadata: { fromCache: !!window.offline } }),
      doc: (id) => ({ set: async (b) => { const m = load(); m.set(id, b); keep(m); }, delete: async () => { const m = load(); m.delete(id); keep(m); } })
    };
    const caps = { db: { collection: (p) => { window.path = p; return col; } }, user: { id: async () => 'u1' }, downloads: { save: async (r) => { window.saved.push(r.filename); return { status: 'saved' }; } } };
    window.claude = { use: async (n) => caps[n] || null };
  });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto(process.env.AUFTAKT_URL || 'http://127.0.0.1:8765/');
  const db = () => page.evaluate(() => JSON.parse(sessionStorage.getItem('fakedb') || '[]'));
  const entries = () => page.evaluate(() => JSON.parse(localStorage['auftakt.v1'] || '{"entries":[]}').entries.length);
  async function round() {
    await page.locator('.tabs a', { hasText: 'Heute' }).tap();
    await page.getByRole('button', { name: 'Ohne Schätzung anzählen' }).tap();
    await page.waitForSelector('.time', { timeout: 10000 });
    await page.getByRole('button', { name: 'Fertig' }).tap();
    await page.locator('#stage .fret button', { hasText: /^6$/ }).tap();
    await page.getByRole('button', { name: 'Weiter' }).tap();
  }
  const data = async () => {
    await page.locator('.tabs a', { hasText: 'Repertoire' }).tap();
    await page.locator('summary', { hasText: 'Deine Daten' }).evaluate((s) => (s.parentElement.open = true));
  };
  await round();
  await page.waitForTimeout(2000);
  assert.strictEqual((await db()).length, 0, 'nothing leaves the device while the copy is off');
  await data();
  await page.getByRole('button', { name: 'Kopie im Claude-Konto: aus' }).tap();
  await page.waitForTimeout(800);
  assert.strictEqual(await page.evaluate(() => window.path), 'data/users/u1');
  assert.strictEqual((await db()).length, 2, 'meta and one month');
  await round();
  await page.waitForTimeout(2200);
  assert.strictEqual((await db()).find(([k]) => k.startsWith('m-'))[1].entries.length, 2);

  // browser data wiped: turning the copy on again brings everything back
  await page.evaluate(() => localStorage.clear());
  await page.reload();
  assert.strictEqual(await entries(), 0);
  await data();
  await page.getByRole('button', { name: 'Kopie im Claude-Konto: aus' }).tap();
  await page.waitForTimeout(800);
  assert.strictEqual(await entries(), 2, 'restored');

  // store unreachable at start: the copy must not be overwritten
  await page.evaluate(() => { const s = JSON.parse(localStorage['auftakt.v1']); s.entries = []; localStorage['auftakt.v1'] = JSON.stringify(s); });
  await ctx.addInitScript(() => (window.offline = true));
  await page.reload();
  await page.waitForTimeout(1500);
  assert.strictEqual((await db()).find(([k]) => k.startsWith('m-'))[1].entries.length, 2, 'untouched while unreachable');
  await page.evaluate(() => (window.offline = false));

  // export goes through the downloads capability
  await data();
  await page.getByRole('button', { name: 'Sicherung speichern' }).tap();
  await page.waitForTimeout(300);
  assert.strictEqual((await page.evaluate(() => window.saved)).length, 1);

  await page.getByRole('button', { name: 'Kopie im Claude-Konto: an' }).tap();
  await page.getByRole('button', { name: 'Kopie im Konto löschen' }).tap();
  await page.waitForTimeout(800);
  assert.strictEqual((await db()).length, 0);
  assert.deepStrictEqual(errors, []);
  console.log('ok');
  await browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
