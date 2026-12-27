'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Core = require('../app/js/core.js');
const Cloud = require('../app/js/cloud.js');

/* A stand-in for one collection of the artifact database. */
function store(fromCache = false) {
  const docs = new Map();
  const log = [];
  return {
    docs, log,
    get: async () => ({ docs: [...docs].map(([id, body]) => ({ id, data: () => body })), metadata: { fromCache } }),
    doc: (id) => ({
      set: async (body) => { log.push('set ' + id); docs.set(id, body); },
      delete: async () => { log.push('delete ' + id); docs.delete(id); }
    })
  };
}

function withEntries(days) {
  const state = Core.createState();
  days.forEach((day, i) => {
    const at = new Date(day + 'T12:00:00').getTime();
    Core.startSession(state, state.activities[i % 5], { predicted: 3 }, at);
    Core.logSession(state, 6, at + 60000, 1);
  });
  return state;
}

test('a copy written and read back restores everything on a fresh device', async () => {
  const before = withEntries(['2026-11-30', '2026-12-01', '2026-12-02']);
  before.activities[0].name = 'Tee trinken';
  before.activities.splice(3, 1);
  before.anchors.push({ id: 'a', cue: 'Kaffee', actId: 'wasser', time: '08:00' });
  const col = store();
  await Cloud.write(col, before, new Map());
  assert.deepEqual([...col.docs.keys()].sort(), ['m-2026-11', 'm-2026-12', 'meta']);
  const after = Cloud.merge(Core.createState(), await Cloud.read(col));
  assert.deepEqual(after.entries, before.entries);
  assert.deepEqual(after.activities, before.activities);
  assert.deepEqual(after.anchors, before.anchors);
});

test('what was deleted does not come back from the copy', async () => {
  const state = withEntries(['2026-12-01', '2026-12-02']);
  state.parked.push({ id: 'p1', text: 'Miete', ts: 1 });
  const col = store();
  await Cloud.write(col, state, new Map());
  // deleted while the copy could not be reached
  const [dropped] = state.entries.splice(0, 1);
  state.parked.length = 0;
  state.gone.push(dropped.id, 'p1');
  const merged = Cloud.merge(state, await Cloud.read(col));
  assert.equal(merged.entries.length, 1);
  assert.equal(merged.parked.length, 0);
  await Cloud.write(col, merged, new Map());
  const fresh = Cloud.merge(Core.createState(), await Cloud.read(col));
  assert.equal(fresh.entries.length, 1);
  assert.equal(fresh.parked.length, 0);
});

test('turning the copy on never drops what is already on the device or in the account', async () => {
  const stored = withEntries(['2026-12-01', '2026-12-02']);
  const col = store();
  await Cloud.write(col, stored, new Map());
  const device = withEntries(['2026-12-20']);
  const merged = Cloud.merge(device, await Cloud.read(col));
  assert.equal(merged.entries.length, 3);
  assert.equal(Cloud.merge(merged, await Cloud.read(col)).entries.length, 3, 'no doubles');
});

test('only changed months are written again, an emptied month is removed', async () => {
  const state = withEntries(['2026-11-30', '2026-12-01']);
  const col = store();
  const sent = new Map();
  await Cloud.write(col, state, sent);
  col.log.length = 0;
  await Cloud.write(col, state, sent);
  assert.deepEqual(col.log, []);
  state.entries = state.entries.filter((e) => e.day !== '2026-11-30');
  await Cloud.write(col, state, sent);
  assert.deepEqual(col.log, ['delete m-2026-11']);
  assert.equal(await Cloud.erase(col), 2);
  assert.equal(col.docs.size, 0);
});

test('a cached answer does not count as an empty account', async () => {
  await assert.rejects(Cloud.read(store(true)), /did not answer/);
});
