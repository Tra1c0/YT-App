/* Optional copy of the data in the viewer's private area of the artifact database.
   Off until the user turns it on. One document for the settings, one per month of entries. */
(function (root) {
  'use strict';

  const Core = typeof module !== 'undefined' && module.exports ? require('./core.js') : root.AuftaktCore;

  function toDocs(state) {
    const docs = { meta: { v: 1, activities: state.activities, anchors: state.anchors, parked: state.parked, gone: state.gone } };
    for (const e of state.entries) {
      const key = 'm-' + e.day.slice(0, 7);
      if (!docs[key]) docs[key] = { v: 1, entries: [] };
      docs[key].entries.push(e);
    }
    return docs;
  }

  /* Nothing has been done with this install yet, so the stored setup may replace it. */
  function isUntouched(state) {
    return !state.entries.length && !state.anchors.length && !state.parked.length &&
      JSON.stringify(state.activities) === JSON.stringify(Core.defaultActivities());
  }

  const union = (mine, theirs) => {
    const have = new Set(mine.map((x) => x.id));
    return mine.concat(theirs.filter((x) => !have.has(x.id)));
  };

  /* Puts stored documents and the device's state together. On a clash the device wins, and what was
     deleted stays deleted. Nothing on the device is removed here. */
  function merge(state, docs) {
    const meta = docs.meta || {};
    const stored = Object.keys(docs).filter((k) => k.startsWith('m-')).sort()
      .flatMap((k) => (Array.isArray(docs[k].entries) ? docs[k].entries : []));
    const gone = new Set(state.gone.concat(Array.isArray(meta.gone) ? meta.gone : []));
    const kept = (list) => (Array.isArray(list) ? list.filter((x) => x && !gone.has(x.id)) : []);
    const fresh = isUntouched(state) && Array.isArray(meta.activities);
    const merged = {
      ...state,
      activities: fresh ? kept(meta.activities) : union(state.activities, kept(meta.activities)),
      anchors: union(state.anchors, kept(meta.anchors)),
      parked: union(state.parked, kept(meta.parked)),
      entries: union(state.entries, kept(stored)),
      gone: [...gone]
    };
    return Core.sanitize(JSON.parse(JSON.stringify(merged)));
  }

  const timeout = (promise, ms) => Promise.race([promise, new Promise((done) => setTimeout(() => done(null), ms))]);

  /* The viewer's own collection, or null where there is none (plain web page, signed out). */
  async function open() {
    const claude = root.claude;
    if (!claude || !claude.use) return null;
    try {
      const [db, user] = await Promise.all([timeout(claude.use('db'), 15000), timeout(claude.use('user'), 15000)]);
      const id = db && user ? await timeout(user.id(), 15000) : null;
      return id ? db.collection('data/users/' + id) : null;
    } catch (err) {
      return null;
    }
  }

  /* Throws unless the store really answered: a cached or missing answer must not count as "empty". */
  async function read(collection) {
    const snap = await timeout(collection.get(), 12000);
    if (!snap || (snap.metadata && snap.metadata.fromCache)) throw new Error('store did not answer');
    const docs = {};
    for (const d of snap.docs) docs[d.id] = JSON.parse(JSON.stringify(d.data()));
    return docs;
  }

  /* Writes what changed since `sent` (a Map of key to JSON), one document at a time. */
  async function write(collection, state, sent) {
    const docs = toDocs(state);
    for (const [key, body] of Object.entries(docs)) {
      const json = JSON.stringify(body);
      if (sent.get(key) === json) continue;
      await collection.doc(key).set(JSON.parse(json));
      sent.set(key, json);
    }
    for (const key of [...sent.keys()]) {
      if (key in docs) continue;
      await collection.doc(key).delete();
      sent.delete(key);
    }
  }

  /* Returns how many documents there were. */
  async function erase(collection) {
    const keys = Object.keys(await read(collection));
    for (const key of keys) await collection.doc(key).delete();
    return keys.length;
  }

  const api = { toDocs, merge, isUntouched, open, read, write, erase };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.AuftaktCloud = api;
})(typeof window !== 'undefined' ? window : globalThis);
