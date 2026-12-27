# Auftakt

Standalone web app (German UI) that helps with getting started: one small proposal, a count-in, and
the day turned into generated music on a record. Unrelated to the Android app in this repository;
the concept, its evidence and its limits are in [KONZEPT.md](KONZEPT.md).

No build step and no dependencies at run time. Data lives in the browser's `localStorage`. Where the
page can reach a per-account store (published as a claude.ai artifact with the `db` and `user`
capabilities), the person can additionally switch on a copy there; it is off by default.

Published artifact: serve the files of `app/` under the same relative paths and declare
`downloads`, `db`, `user` and `ui` (`claims: "all"`). Without them the page still works; saving files
falls back to a plain link. The viewer refuses the screen wake lock, so the screen can turn off during a
session there.

## Run

```sh
python3 -m http.server 8765 --directory auftakt/app   # then open http://127.0.0.1:8765
```

## Test

```sh
node --test auftakt/tests/*.test.js     # planner, store, comparison, composer
node auftakt/tests/e2e.js               # whole loop in Chromium (needs the server above and Playwright)
node auftakt/tests/regress.js           # defects found once: double taps, two tabs, undo, focus, ...
node auftakt/tests/account.js           # account copy, against a stand-in for the host
```

## Files

| File | Purpose |
| --- | --- |
| `app/index.html`, `app/styles.css` | page shell and look |
| `app/js/core.js` | data model, proposals, comparison, calendar export (pure) |
| `app/js/cloud.js` | optional account copy: documents, merge, write only what changed |
| `app/js/composer.js` | day to notes, record rings, guitar tab (pure) |
| `app/js/audio.js` | synthesised instruments, scheduler, offline render, MP3 |
| `app/js/record.js` | canvas record |
| `app/js/app.js` | screens and session flow |
| `app/vendor/lame.min.js` | lamejs 1.2.1 MP3 encoder (LGPL, licence beside it) |
| `app/fonts/` | Big Shoulders Display, Atkinson Hyperlegible (OFL) |

## Rules that are easy to break

- The record must draw exactly what is played: both come from `Composer.barEvents`; a unit test
  compares them.
- The stored format is `v: 1`. Whatever people saved must keep loading (`Core.sanitize`).
- The guess is not shown while the rating is asked for.
- Claims in the UI stay as modest as the table in KONZEPT.md.
- Nothing is written to the account copy before it has been read once, so an unreachable or empty
  device can never overwrite it.
- Every deletion adds the id to `state.gone` (and undo takes it out), or the copy brings it back.
