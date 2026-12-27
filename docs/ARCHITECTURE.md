# YT – code map

The code map for whoever changes the code: where each part lives, how the parts connect and what
broke before. Read only the section of the area you touch: its start line is printed at session
start, or run `python3 -I scripts/docs_sync.py --toc docs/ARCHITECTURE.md`.

Rules for this file: every YT Kotlin file (`Yt*.kt` anywhere, everything under `Y/`) is named
here, by file name, class stem or a glob such as `YtMiniClay*.kt`; `--check` fails otherwise.
Facts are sorted by area, never by round (history lives in git). Blocks between
`<!-- gen:… -->` and `<!-- /gen:… -->` are generated: do not edit them, run
`python3 -I scripts/docs_sync.py --write`.

Short forms: `J/` = `app/src/main/java/com/github/libretube/`, `Y/` = `J/ui/yt/`,
`R/` = `app/src/main/res/`, `T/` = `app/src/test/java/com/github/libretube/`.
"Package A–E" = the five feature packages of round 12, still used in file comments and pref
files: A mini player, B minimize drag, C player gestures, D home and feed, E comments scene.

## Contents

<!-- gen:toc -->
- **Basics** – Fork facts, conventions, the module hooks every feature plugs into, shared state.
- **Designs** – The design enum, palettes, fonts, motion, haptics, glass, navigation, headers, design switch.
- **Mini player** – Docked mini player per design, peek, minimize drag, throw, parked page, restore, soft close.
- **Player page** – Watch pages, player gestures (package C), ratings, comments scene, rotation and fullscreen.
- **Playback service** – Service, modules, queue, positions, speed, loudness, music, battery, floating player.
- **Home, feed, search, shorts** – Tabs and screens, feed engine and rules, cards, watched marks, titles, search, Shorts.
- **Sound, Frequency, Synthwave** – Sound engine and the two sound-reactive designs.
- **Account, update, settings, diagnostics** – Sign-in, in-app update and release notes, settings screens, guide, crash report, storage, security.
- **Build, CI, tests, docs system** – Local build, workflows, emulator checks, tests, the docs check.
- **Pitfalls** – Mistakes that happened more than once: check them in every review.
- **File inventory** – Generated list of every YT Kotlin file by package.
<!-- /gen:toc -->

## Basics

> Fork facts, conventions, the module hooks every feature plugs into, shared state.

- `auftakt/` is a separate web app (no part of the APK, no Gradle module); details in the README inside that folder.
- Fork of LibreTube 32.1 (commit 9380ab045). Package `app.tra1c0.yt`, version name `32.1-yt.N`,
  version code `72*100000 + N` (N = CI run number, env `YT_BUILD_NUMBER`).
- Kotlin, Views + Jetpack Compose, media3 (version in `gradle/libs.versions.toml`), minSdk 26,
  targetSdk 36. Comments in English, plain, explaining why.
- YT code goes into new `Yt*` files (or under `Y/`); upstream LibreTube files get small hunks
  only, so upstream merges stay possible. Every change to an upstream file gets a row in
  `MODIFICATIONS.md` (German GPL change list; columns date, change, `**LibreTube:**` files /
  `**YT:**` files).
- Strings: `R/values/yt_*.xml` and the same file with the same keys in `R/values-de/` (checked by
  `scripts/check-strings.sh`), grouped by domain (`yt_strings_player.xml`, `yt_strings_feed.xml`, etc.).
- Page modules (player page side): `Y/player/YtPlayerHost.kt` (PlayerFragment implements it),
  `Y/player/YtPlayerModules.kt` (fixed module list: mini `YtMiniModule`, minimize
  `YtMinimizeModule`, player gestures `YtPlayerGestureModule`, scene `YtSceneModule`, stream error card `YtStreamErrorModule`, battery cue
  `YtBatteryCueModule`). Module hooks include `onConfigurationChanged`.
- Service modules: `J/services/YtServiceModules.kt` (commands travel in the `yt_cmd` bundle key);
  modules `YtLoopModule`, `YtScrubModule`, `YtSessionModule` (time box), `YtSoftCloseModule`,
  `YtBatteryQualityModule`, `YtSoundModule` (details in their areas).
- Activity hooks: `Y/YtActivityHooks.kt` (main activity lifecycle for round-12 features; package D
  opens the intent chooser on a cold start and after 30 min away; empty, it changes nothing).
- Start guard: every YT call at app start (`LibreTubeApp.onCreate`) and in the activity hooks runs
  inside `ytStart(part) { }` (`J/util/YtStartGuard.kt`): a failing part is logged and listed in the
  Diagnose line "Start" instead of crashing every launch. Overlays are lazy: `YtSsiLayer` builds its
  view on the first open, `YtAmbilightLayer` is attached only while `yt_ambilight` is on.
- Background fetch gate: `J/util/YtFetchGate.kt` (+ pure `YtFetchGateRules.kt`): one background
  fetcher at a time (archive runs, SSI feed phase, Deep, dead-subs scan) and ONE shared pause after a
  bot check or 429 (the archive's throttle state); Diagnose line "Abruf-Gate". Playback is never gated.
- Shared state: `Y/YtDock.kt` (dock progress, peek, slab, hover, drops), `Y/YtDrag.kt` (drag
  sessions, `miniBounds`, drop cards, `YtDragLayer` overlay that never takes touches),
  `Y/YtPlaybackClock.kt` (position flow + tagged seeks), `Y/YtOverlays.kt` (open-overlay counter).
- Settings screen "Gesten & Interaktion": `J/ui/preferences/YtInteractionSettings.kt`, root
  `R/xml/yt_interaction_settings.xml`, one `R/xml/yt_r12_*_prefs.xml` per package
  (`a`…`e`, `search`, `shorts`).
- Other docs (read only when the task concerns them): `docs/DESIGNS.md` (designs in detail,
  German), `docs/DESIGN-MASSE.md` (reference measures), `docs/BUTTONS.md` (inventory of every
  control), `docs/KONTO.md` (sign-in), `docs/SICHERHEIT.md` (security), `docs/INSTALLATION.md`,
  `docs/RUNDE-7.md` (motion rules of round 7).

## Designs

> The design enum, palettes, fonts, motion, haptics, glass, navigation, headers, design switch.

<!-- gen:designs -->
15 designs (enum `YtDesign`, in picker order): `STANDARD`, `YOUTUBE`, `MOVO`, `AFTER`, `SIDE`, `CLAY`, `EDITORIAL`, `GLASS`, `POP`, `SHAPES`, `FROST`, `KIESEL`, `FREQUENCY`, `SYNTHWAVE`, `CUSTOM`.
<!-- /gen:designs -->

- `J/helpers/YtDesign.kt`: the enum (key, overlay style, brand font, `labeledNavigation`, `light`),
  plus `hasShortsTab`, `soundReactive`, wordmark and timeline colour. Pref `yt_design`. `STANDARD`
  = classic LibreTube look; YT code mostly checks `palette == null`. User-facing names: Formen =
  `SHAPES`, Glas = `GLASS`, YouTube neu = `YOUTUBE`.
- A new design: add it to `T/ui/yt/YtDesignRegistryTest.kt` (checks every design has palette,
  signature, mini player, nav, search kind, picker entry) and everywhere the compiler and that test
  point to.
- `Y/YtTheme.kt`: `YtPalette` per design (`YtPalettes.*`, dark variants of the light designs via
  `ytDayNight`), `YtFonts`, `ytScale` (width scaling, see `docs/DESIGN-MASSE.md`), `YtSignature`,
  `YtTheme()` composable.
- Light/dark: `J/helpers/YtDesignDark.kt` (pref `yt_design_dark` L/D/A) sets the night mode in
  `BaseActivity.attachBaseContext`; `J/helpers/YtThemeRefresh.kt` bumps a generation so activities
  rebuild without a restart; `J/helpers/YtAppearanceOptions.kt` decides which settings rows show.
- Design switch without restart: `BaseActivity.ytApplyNewLook()` recreates while in front, so the
  window stays attached and MotionLayout copies its start/end sets from the XML before
  `YtNav.attach`/`float()` changed the constraints. `YtMotionAccess.takeViewsAgain`
  (`app/src/main/java/androidx/constraintlayout/motion/widget/YtMotionAccess.kt`, called at the end
  of the YT layout setup in `MainActivity.onCreate`) reloads the scene when already attached
  (Pitfall P3).
- Motion: `Y/YtMotion.kt` (`YtMotionPrefs`, `ytSpec` snaps when motion is off). Gesture toolkit
  `Y/YtGestures.kt` (`ytRubberBand`, `ytSwipe`); phone tilt `Y/YtTiltSensor.kt`
  (`rememberYtGravity`, `ytLightAngle` for the glass light edge). Motion rules: `docs/RUNDE-7.md`.
- Haptics: `Y/YtHaptics.kt` (+ `Y/YtVibes.kt`, `Y/YtHapticTexture.kt`, per-design `*Textures.kt`),
  pref `yt_haptics`.
- Glass: vendored Kyant backdrop (`third_party/backdrop/`, sources under
  `app/src/main/java/com/kyant`), `Y/YtLiquidKit.kt`, `Y/YtLiquidNav.kt`, `Y/liquid/`
  (`DampedDragAnimation.kt` selection spring, `InteractiveHighlight.kt` glow under the finger,
  `LiquidGestures.kt` press/drag tracking, `YtViewBackdrop.kt` the screens below the floating nav
  as the glass backdrop).
- Classic screens in the design: `R/values/yt_classic.xml` (+ `values-night`), `Y/YtClassic.kt`;
  layouts `R/layout/yt_preference*.xml`.
- Shared shapes and surfaces: `Y/YtShapes.kt` (`CookieShape`, `BlobShape`, `MorphRoundRectShape`,
  `FeatureShape`), `Y/YtSurfaces.kt` (pills and cards of the shared screens per
  design), `Y/YtPebbles.kt` (Kiesel pebble physics), `Y/YtImages.kt` (largest thumbnail for
  full-bleed images), `Y/YtContrast.kt` + `Y/YtInk.kt` (text contrast, Pitfall P1).
- Navigation: `Y/YtNavBar.kt`, `Y/YtNavDesigns.kt`, long press `Y/YtNavHold.kt`;
  `J/ui/views/YtBottomNavigationView.kt` (floating bar: touches beside the drawn bar reach the
  content). Headers: `Y/YtHeader.kt` (`YtChrome` holds the search callbacks; `overlayHome`).

- Own design "Eigenes" (`CUSTOM`, theme builder stage TB-1, see `docs/ETAPPEN.md`): the
  surfaces are rendered from a theme document. Package `Y/builder/`:
  - Pure: model `YtThemeModel` (schema 1, tokens, six component node trees, layout FLOW_H/FLOW_V/
    GRID/FREE, size rules, per-corner radii + smoothing, fills/strokes/shadows/glow, overrides,
    states, reserved `animations`), `YtColor`, `YtThemeCodec` (JSON + migration, never throws),
    `YtThemeValidate` (clamp, ids, depth/node caps), `YtLayoutEngine` (one measure per child,
    conflicts), `YtSnap` (hysteresis snap-in/out, priorities, equal spacing, grid), `YtHistory`
    (undo/redo, coalescing), `YtResponsive`, `YtDocOps`, `YtTokensResolver`, `YtThemeSeeds`,
    `YtThemeZip` (.yttheme with checks), `YtEditorDrag`, `YtEditorChecks` (4.5:1, 48 dp),
    `YtFrameStats` (P50–P99, jank).
  - Android/Compose: `YtBuilderActive` (active theme as snapshot state), `YtBuilderFonts`,
    `YtBuilderInks`, `YtBuilderPaint` (`YtCornerShape`), renderer `YtThemeRender` (per-node state,
    drawWithCache, failing node → hatched placeholder), `YtBuilderScreens` (feed, chips, header,
    bar), `YtBuilderStore` (`filesDir/yt_themes/<id>/` theme.json, assets/, versions/), safe mode
    `YtBuilderSafeMode` (crash marker `yt_themes/crashed`, `YtCrashLog` calls `onCrash`; next start
    falls back to the previous design with repair/reset), editor `YtThemeEditorActivity` (own
    Material 3 window) + `YtEditorState`, `YtEditorCanvas`, `YtEditorPanels`, `YtEditorMetrics`
    (JankStats, Diagnose "Theme-Editor"), settings row `YtThemeEditorPreference`.
  - `J/helpers/YtBuilderMode.kt` (prefs `yt_custom_*`: light, wordmark, timeline, base design,
    previous, disabled; read before any theme file); mini player `Y/mini/YtMiniCustom.kt`.
    Search inks, Shorts look, haptics and classic overlay follow the base design (`ThemeHelper`).
    `YtDesign.light` is open: CUSTOM is light only when the theme has both looks.
  - Animator (stage TB-2, theme schema 2; migration keeps old raw data in `animationsLegacy`):
    pure `YtAnimModel` (tracks, keyframes, easing/springs, groups, state rules, custom states,
    `YtAnimSupport`), `YtAnimMath` (Bézier easing, OKLab blend, closed-form spring), `YtAnimEngine`
    (frame-time stepping, last-started-wins from the current value, springs keep velocity, snap when
    motion is off), `YtAnimControl` (groups, conflicts, state machine), `YtAnimPresets` (23),
    `YtAnimValidate` (+ `YtAnimOps`), `YtAnimTimeline`. Android: `YtAnimRuntime` (one engine per
    component instance; triggers: touches, feed visibility/scroll/loading, chip/tab selection,
    player playing via `YtPlaybackClock`; Diagnose "Animator" with planned vs. real run length),
    editor tab `YtAnimPanel` and `YtAnimTimelineView` (timeline + curve editor). Mini player
    (`scene.finger` → `YtAnimInput.events`, docked/playing signals) and bar (`ytAnimHostLayer`,
    `bareRoot`) animate in the app too; loops pause while hidden (`YtAnimInput.shown`).
  - Vector (stage TB-3, theme schema 3): pure `YtVector` (points, subpaths, fill rule, shape spec,
    mask, motion path, morph target), `YtPathGeom` (+ `YtPathCache`), `YtPathOps` (point ops, RDP,
    smooth, join/split, reverse), `YtPathBoolean` (union/subtract/intersect/exclude by planar
    overlay, outline stroke), `YtShapeGeom` (parametric shapes, RoundedPolygon), `YtMorph`
    (graphics-shapes morph or arc-length resampling, "angenähert" flag), `YtMotionPathEval`
    (+ `YtMotionRecord`), `YtPenModel`. Android: `YtVectorRender` (style, mask clip, morph/motion
    cache; render hooks `livePath`/`reduced`), `YtVectorEditor` (+ `YtVectorStats`, Diagnose
    "Vektor"), `YtPenTool`, `YtVectorPanel` (pen/point/recording panels, Form tab). Animator props
    PATH and MORPH.
  - Stage 1/2 gap fixes: pure `YtTapArbiter` (tap waits for the double-tap window only where a
    double-tap trigger exists), `YtReorderAnim` (spring from old places after a flow drop, via
    `YtRenderHooks.placeOffset`), `YtImageImport` (format by bytes, limits, downscale to 2048 px /
    4 MP, PNG/JPEG/WebP), `YtStatePatchRule` (state patches skip properties the animator owns;
    patch order); `YtBuilderImages` (off-main bitmap cache for IMAGE fills). Mini player of
    "Eigenes" renders the MINI node tree in `Y/mini/YtMiniCustomUnder.kt`; a THUMBNAIL slot draws
    nothing over the video, only its outline along `YtMiniScene.picture`/`pictureMoves`.

## Mini player

> Docked mini player per design, peek, minimize drag, throw, parked page, restore, soft close.

- Framework `Y/mini/`: `YtMiniDesign` (per-design object: geometry, `constrain`, `Under`/`Over`
  composables, motion, peek, haptics, `underAlpha`/`overAlpha`, `land()`), `YtMiniHost` (wires it
  into the MotionLayout end/peek sets, publishes bounds, crop, landing), `YtMiniGeometry` (pure px
  geometry, tested), registry `YtMiniDesigns`, neutral parts `YtMiniParts` (preview, drop hover,
  glyph flash), what a design may do to the picture `YtMiniPictureRules` (its crop and its layer over
  the picture end when the view moves into the picture-in-picture or fullscreen window), vocabulary `YtMiniLook` (marks, bars, frames, landings), moments with a feel
  `YtMiniTextures`, page module `YtMiniModule` (package A: long-press preview, double tap, next
  video, drop feedback), touches handed over by MotionLayout `YtMiniTouch`, dock maths
  `YtDockMath`, bar corner under a docked player `YtMiniDockBar`.
- The mini player as part of the nav bar: `Y/YtMiniPlayer.kt` (`YtMiniPlayer.attach`, three
  joints `YtMiniJoint`: stacked, bulging, tucked).
- One family of files per design in `Y/mini/` — `YtMini` + design name: the design object, `…Layout` px
  geometry, `…Under` body composable, `…Over` layer over the picture, `…Textures` haptics,
  `…Parts`/`…Math` helpers:
  - Standard (classic LibreTube look + preview): `YtMiniStandard.kt`
  - YouTube neu "Rote Naht": `YtMiniYouTube.kt`, `YtMiniYoutube*.kt` (`YtMiniYoutubeParts` is
    shared with Frequency)
  - Movo `YtMiniMovo*.kt`, After `YtMiniAfter*.kt`, Side `YtMiniSide*.kt`, Clay `YtMiniClay*.kt`,
    Editorial `YtMiniEditorial*.kt`, Pop `YtMiniPop*.kt`, Formen `YtMiniShapes*.kt`, Frost
    `YtMiniFrost*.kt`, Kiesel `YtMiniKiesel*.kt`, Frequency `YtMiniFrequency*.kt`, Synthwave
    `YtMiniSynthwave*.kt`
  - Glas: `YtMiniGlass.kt` (slab shared with the Glas bar), `YtGlassLayout.kt`, `YtGlassOver.kt`,
    `YtGlassSlabShape.kt`; soft edges copy video frames with PixelCopy: `YtMiniBleed.kt` +
    pure `YtBleedMath.kt`.
- Seamless minimize (opt-in per design, round 29; pilot Formen): `YtMiniDesign.merge(palette)`
  returns a `YtMiniMerge` (bar radius, body inset/radius, fillet, bar and page colour, dp/ARGB);
  pure `Y/mini/YtMiniMerge.kt` (`YtMiniMergeMath`: `window` per progress, `color`, `pageAlpha`,
  `underAlpha`, `clipAllowed`, `pictureCorner`, motion-off steps). With a merge the host fades
  `player_scrollView`, rounds the picture's outline to stay inside the window (P5) and cuts at
  the bar only for throw/rise/docked drags (`YtMinimizeModule.fromPage` = drag from the open page
  → no cut). `YtMiniScene.pageProgress` = the page's own progress (stays 1 while thrown). Opt in:
  override `merge`, draw the body in `Under` from `YtMiniMergeMath.window` (Formen:
  `shapesWindowPath` in `YtMiniShapesUnder.kt`).
- Video limits: the SurfaceView is clipped by an outline only (round rect; path on newer APIs);
  shapes like the Formen cookie are drawn over the video in the body colour (Pitfall P5).
- Touch on the player page: `J/ui/views/SingleViewTouchableMotionLayout.kt`, a state machine (IDLE,
  PENDING, LEGACY, PEEK, DRAG) with delegates `MiniTouch` and `MinimizeDrag`; with no delegate it
  behaves like upstream. A drag whose UP never came is released at the next DOWN.
- Peek: `yt_peek_set` / `yt_peek` in `R/xml/player_scene.xml`, spring-driven, listener fan-out
  muted while peeking.
- Minimize drag (package B) under the finger: `Y/mini/YtMinimizeDrag.kt` + pure solver
  `Y/mini/YtUnderFinger.kt`, module `Y/mini/YtMinimizeModule.kt` (`onConfigurationChanged` drops
  remembered places), `Y/mini/YtMinimizeGeometry.kt` (`drivable`: docked ≥ 48 dp below open,
  guards every drag start, else the classic drag takes over).
- Dock offset: the activity container's dock offset is re-applied by `YtMotionAccess.reapply()`
  when the bar's height changes; `MainActivity.writeContainerKeys()` re-writes the dock keyframes
  after `takeViewsAgain` reloads (Pitfall P4). The container (20 dp) sits above the bar (4 dp): a
  mini player half BEHIND the bar means the page is shifted down and cut by `clipToBar`, not a
  wrong dock offset.
- Landscape / rotation: a page re-created for the same player starts through `Y/mini/YtPageStart.kt`
  once attached (docked again if `PlayerViewModel.ytDocked`).
- Throw away: `clipToBar` cuts while `YtDockMath.clipsToBar` says so (the bar's `YtDock.progress`
  OR the page's own transition at rest at the end, not peeking). `undock()` lets the bar go in a
  300 ms animator while the page still falls. A throw always ends closed
  (`YtDockMath.throwOverdue`, 1500 ms, plus a posted 1600 ms fallback); the classic
  `closeMiniPlayer` closes on animation end or a 600 ms fallback.
- Parked page: `YtMiniHost.watchParked` (in the preDraw `boundsCheck`) moves a docked page that
  rests at its end but is still shifted, with no owner (drag/throw/rise), back to 0 after 300 ms
  (`YtDockMath.parked`, `PARKED_MS`).
- Restore ("Abos" held after a close): `Y/mini/YtMiniRestore.kt` (+ pure `YtMiniRestoreRules.kt`)
  keeps the closed session 10 min in memory; `ytRememberClosed()` at the 4 close points in
  PlayerFragment, `forget()` in `NavigationHelper.navigateVideo`. The restart waits for the old
  service's end (`AbstractPlayerService.onDestroy` → `YtMiniRestore.serviceGone()`), at most the
  1.5 s settle time since the close, so the dying service does not clear the restored queue.
  Long press: `ytNavHoldArea` on the bar, `ytNavHoldTarget(id)` on the Abos tab (initial pass);
  classic bar via `setOnLongClickListener`. Starts docked through
  `YtPageStart.start(docked = true)` (`takeStartDocked`); the host's dock haptic is muted once.
  Step times (`YtMiniRestore.mark`) show in Diagnose as "Mini restore"
  (hold/navigate/page/armed/docked|fallback/rise/landed, ms since the long press): ask the user
  for that line when a restore feels slow.
- Rise animation: `YtPageStart.start(rise = true)` → `YtMiniHost.armRise` hides the page after
  attach, the docking runs unseen, then `startRise` moves it up from behind the bar (reverse of the
  throw-away, cut by `clipToBar`) with the design's minimize curve, then `design.land()`. Pure
  rules `Y/mini/YtMiniRiseRules.kt`; motion off or rotation → no rise. The rise also starts 450 ms
  after `armRise` if the docking's completion has not come.
- Soft close (60 s): page side `Y/mini/YtSoftClose.kt` (own MediaController keeps the service,
  60 s timer, resume, release, `beforeNavigate` gate in `NavigationHelper.navigateVideo`), service
  side `J/services/YtServiceSoftClose.kt` + `YtSoftCloseModule` (commands `soft_close`/`soft_open`),
  pure `Y/mini/YtSoftCloseRules.kt`. The fragment is removed as on a normal close; only service,
  ExoPlayer, buffer and queue live on. Soft close: pause, audio focus off, `removeSession` (media3
  drops the notification and foreground), backstop end after 65 s. While soft-closed the session
  forwarder ignores play/next/prev, media buttons are swallowed, other packages get no session,
  `onTrimMemory` (moderate and worse) releases. Resume: new PlayerFragment with `alreadyStarted`,
  docked + rise, `soft_open(play)` once its controller connects. Another video: the kept player is
  released first, navigation reruns on `serviceGone` (max 1.5 s, then the START path reuses the
  service and ends the soft close). Only online non-live videos in READY/BUFFERING are kept.
  Debugging: anything odd around closing, restoring or media buttons → look here first.

## Player page

> Watch pages, player gestures (package C), ratings, comments scene, rotation and fullscreen.

- Watch pages: `Y/YtWatchPages.kt`, `Y/YtWatchDesigns.kt` (per-design parts, e.g.
  `FrequencySubscribe`), `Y/MovoWatch.kt`, `Y/SideWatch.kt`, `Y/YouTubeWatch.kt`, attach
  `Y/YtWatch.kt` (`YtWatch.attach`). Edge under the video: `Y/YtWatchEdge.kt` drawn on
  `J/ui/views/YtEdgeScrollView.kt` (the scrolling area below the player). Video colours under the
  player: `J/helpers/YtVideoColors.kt`. Side insets `Y/YtSideInsets.kt`; cutout strips painted by
  `Y/YtSideFill.kt`.
- Time bars `J/ui/views/{DismissableTimeBar,MarkableTimeBar,ChapterTimeBar}.kt`; upstream gestures
  `J/ui/listeners/PlayerGestureController.kt`. Fullscreen moves the player into a plain Dialog:
  overlays there are Views (no Compose owners).
- Player gestures (package C) in `Y/player/`: module `YtPlayerGestureModule`, switches
  `YtPlayerGesturePrefs` (`R/xml/yt_r12_c_prefs.xml`), HUD look `YtPlayerHudStyle`, HUD spring
  `YtSpring`.
  - Time magnifier: levels `YtScrubPrecision`, lens `YtScrubLensView`, live picture `YtScrubLive`
    (with the service's `YtScrubModule`: fast seeks, no sound).
  - Rewind memory: rule `YtRewindMemory`, page glue `YtRewindChip`, chip `YtReturnChipView`.
  - Explanation loop: `YtLoopPlan`, `YtLoopController`, `YtLoopSheet`
    (`R/layout/yt_r12_c_loop_sheet.xml`), `YtLoopChipView`, saved loops `YtLoops`; the service
    runs it (`YtLoopModule`).
  - Hold and drag on the video: `YtHoldGesture`, `YtHoldDirection`, `YtHoldLayout`,
    `YtHoldTilesView` (scales the content frame, never the surface), `YtHoldTileStyle`.
  - Share onto the timeline: rules `YtSharePlan`, `YtShareScrub`, `YtShareScrubSource`,
    token `YtShareTokenView`.
  - `YtPlayerTouch` tracks finger + long press for `PlayerGestureController`; `abort()` ends a
    gesture when `useController` turns off mid-gesture (the minimize drag disables the controller
    before the parent's CANCEL arrives).
- Description links: pure `Y/YtDescriptionLinkRules.kt` (HTML/plain description → lines and links,
  type: timestamp/channel/video/external, ad + affiliate detection with heading reach, fold ranges;
  tests in `T/ui/yt/YtDescriptionLinkRulesTest.kt`), UI `Y/YtDescriptionLinks.kt` (overview
  composable `YtDescriptionLinks` inside `WatchDescription` of `Y/YtWatchPages.kt`, seek via
  `LocalYtDescriptionSeek` from `YtWatch`, `YtSponsorFold` folds ad blocks in the text,
  `YtDescriptionClassic.bind` for STANDARD's `DescriptionLayout`, `YtDescriptionNav.openInApp`
  opens channel/playlist links in the app from `PlayerFragment.handleLink`). `@handle` channels
  resolve via `getChannelByName` → `youtube.com/@name`.
- Chapter double tap: pure `Y/player/YtChapterTap.kt` (reuses `YtHoldDirection` chapter maths),
  label `Y/player/YtChapterTapLabel.kt`, pref `yt_double_tap_chapter`; `CustomExoPlayerView`
  rewind/forward take an optional chapter target, `PlayerGestureController.ytDoubleTapFraction`.
- Ratings: `Y/YtRateHold.kt` (`ytRateHold`, like/dislike hold tiles), `Y/YtRatings.kt` (pref
  `yt_ratings`), InnerTube like endpoints in `Y/account/YtInnerTube.kt` (not verified against
  YouTube; Movo and Side have no like button).
- RYD dislikes: `J/api/YtDislikes.kt` (`instance`, 8 s limit, asked for after the video has loaded by
  `PlayerFragment.ytLoadDislikes` and `DownloadService`, never part of loading the streams); classic
  `DescriptionLayout` (STANDARD) shows them; in the designs pure `Y/YtSentiment.kt` (share, colour
  stops, per-design bar) drawn by `ytRateHold`; 600 ms hover reveals the count in the dislike tile.
- Comments follow the scene (package E): `J/helpers/YtCommentMoments.kt`, spoiler mark
  `J/helpers/YtSceneUnlock.kt` (grows only by watching), state `J/ui/models/CommentScene.kt`,
  `Y/scene/` (`YtSceneModule` feeds the clock, `YtSceneCompose` chips/reveal/text, `YtSceneSheet`
  scene part of `CommentsMainFragment`), adapters `J/ui/adapters/CommentsSceneAdapter.kt`,
  `CommentRowBinder.kt`. Private notes at a video position: `J/helpers/YtNotes.kt`.
- Landscape / fullscreen exit: MainActivity handles rotation itself (manifest `configChanges`, Pitfall
  P11). `unsetFullscreen(rebuildAfter = true)` rebuilds the page via `restartActivityIfNeeded`,
  decided by pure `Y/player/YtPageLayoutRules.kt` (uses the orientation locked NOW, not the
  setting). `PlayerViewModel.ytWindowed` keeps the page windowed while landscape (set by every user
  exit, cleared by portrait or explicit fullscreen; `YtPageLayoutRules.windowedAfter`,
  `autoFullscreenOnChange` = only a real rotation). The fullscreen Dialog's back also rebuilds; no
  portrait request during a recreate (`BaseActivity` checks `lastNonConfigurationInstance`).

## Playback service

> Service, modules, queue, positions, speed, loudness, music, battery, floating player.

- Stream load failure: `OnlinePlayerService.startPlayback` catch → `ytLoadFailed`; pure
  classifier `J/util/YtStreamError.kt` (exception cause chain → kind; `removesFromFeed`,
  `retryMayHelp`, queue rules; YouTube now answers private videos with LOGIN_REQUIRED "Please sign
  in", mapped to SIGN_IN_REQUIRED), glue `J/services/YtStreamFailure.kt` (playlist-metadata keys
  `yt_stream_error`/`yt_stream_error_detail`, texts, queue kept aside on a fresh start and restored,
  `forget` deletes gone videos from the feed DB via `SubscriptionsFeedDao.ytDeleteVideo` and later
  queue copies, `leave` on the next navigate). Page card: module `Y/player/YtStreamErrorModule.kt`
  (retry / open in YouTube / next; `YtPlayerHost.clearVideoDetails`). Toast only when no page shows.
- Tried again without the user: pure times `J/util/YtAutoRetry.kt` (a bot check twice before the page
  shows it, then after 30/90/240 s; a lost connection after 15/45/120 s; both at once on another
  network), `J/util/YtReloader.kt` (behind the card, only while the player is in sight:
  `YtStreamFailure.inSight`), `J/util/YtNetworkChanges.kt` (the network in use and its changes). A bot
  check hangs on the IP address, so it can be bridged and made rarer, never excluded.
- Streams for what the user sees come from `J/api/YtStreams.kt` (`instance`; `J/util/YtStreamsCache.kt`:
  last 4 videos for 5 min on the same network, related videos of 30 videos for 2 h; after a bot check
  the background fetchers pause through `YtFetchGate.reportBlock` and `related` loads nothing new).
  Downloads and the archive need fresh urls and ask `MediaServiceRepository` themselves.
- One load at a time: `J/util/YtLatestJob.kt` (`AbstractPlayerService.ytStart`): a newer video ends the
  load before it. The saved position is read before `prepare`, and the first SABR request names it.
- SABR (`J/player/`): `parser/SabrTransport.kt` (one OkHttp request per answer, read as a stream,
  cancelled with its load, feeds the bandwidth meter), `parser/SabrException.kt` (an IOException;
  `staleStreams` = load the streams anew), `parser/SabrClient.kt` (redirects, back-off, pending tokens,
  `deselectVideo` for audio only). PoTokens: `J/api/poToken/YtPoTokens.kt` is the seam for tests, one
  WebView makes them in the background with time limits, kept per video.
- Connecting to a player service: `J/helpers/YtConnectRules.kt` (tries and pauses of
  `BackgroundHelper.startMediaService`, which reports a service that is gone or never came).
- Downloads: `J/services/DownloadService.kt` with the pure queue `J/services/YtDownloadQueue.kt`
  (running, waiting, paused; a place is held until the writer has ended). A SABR download stores
  `nextSegment` and `savedBytes` per `DownloadItem` (DB version 26) and goes on there. Export of a
  download: `DownloadExportDialog` (the export runs on its own, the dialog waits for it).
- `J/services/AbstractPlayerService.kt`, `OnlinePlayerService.kt`, `OfflinePlayerService.kt`;
  notification `J/util/NowPlayingNotification.kt`.
- `J/services/YtPlaybackGuards.kt`: `YtForegroundHold` (keeps the service in the foreground while
  `navigateVideo` clears and reloads the player, Pitfall P8) and `YtLiveRecovery` (up to 3 retries
  for live errors). Fallback notification `J/services/YtResumeNotification.kt`.
- VOD errors: `J/services/YtPlayRecovery.kt` + `AbstractPlayerService.tryRecover`. The player's own
  ones and lost connections → `prepare()` again, refused or used up urls → the streams anew at the
  same position; after 3 tries at one place it gives up with the lasting card, and the service stays.
- Offline audio-only without an audio file plays the video file's sound
  (`J/services/YtOfflineAudio.kt`).
- Time box in the service (package D): `J/services/YtSessionModule.kt` (counts played time, planned
  end points as PlayerMessages, holds autoplay when the budget is used).
- Queue: `J/util/PlayingQueue.kt` (+ `revision`, `upcomingCount`, `ytInsertNext`, `ytAppend`,
  `ytKeepQueue`), pure rules `J/util/YtQueueEdit.kt`; `PlayerData.keepQueue` honoured in
  `NavigationHelper`. Cards handed to the queue: `Y/YtQueue.kt` + rule `Y/feed/YtQueueRule.kt`.
- Watch positions: `J/services/YtPositionLedger.kt` (owned by AbstractPlayerService, listener on the
  player, 5 s tick on the service handler while playing, coalesced IO writes through the existing
  `updateWatchHistoryEntry`), pure `J/services/YtPositionRules.kt` (persist decision, < 5 s only
  after a seek, finished = DatabaseHelper rule or ≥ 95 %, switch/transition snapshot choice).
  The video id comes from the media item's extras, a snapshot only after that item was READY.
- Seen ledger: `J/util/YtSeenLedger.kt` (file `yt_seen.json`; `entries` flow; `note()` is called by
  `YtPositionLedger.persist` for every snapshot and keeps an in-memory `Track` per video; `isSeen`,
  `finished`, `contains`; `markSeen`, `markUnseen`, `forget`, `clear`, `adopt`, `warm`; backup field
  `BackupFile.ytSeen`; Diagnose "Gesehen"), pure `J/util/YtSeenRules.kt`: finished = playback ended
  or at most 60 s left after 75 % of the PLAYER's duration; played = a stretch without a jump led
  there or half of the video was played (`track`, `played`); `finished(entry)` keeps the hide
  filter's stricter rule. Every "seen" decision reads it: `Modifier.ytSeen`/`ytSeenTop`,
  `YtTopicChip`, `YtSeenRow`, the Abos order in `YtSubscriptions`, `rememberYtVisible`, `YtFeed`,
  `YtArchiveRunner`, `YtSsiEviction`, `DatabaseHelper.isVideoWatched`, the hold menu row in
  `YtQuickSheet`. Hooks in LibreTube: `LocalUserDataRepository` and
  `LibreTubeSyncServerUserDataRepository` (manual "watched" = position `Long.MAX_VALUE` →
  `markSeen`; `removeFromWatchHistory` → `forget`), `WatchHistoryFragment` (the box "also clear
  watch positions" → positions and `clear()`), `YtImport` (`adopt`), `LibreTubeApp` (`warm`).
  Triggers: tick, pause, seek, `navigateVideo` (`beforeSwitch`), media item transition, ended,
  error, soft close, onDestroy (immediate), onTrimMemory. `saveWatchPosition()` flushes the ledger;
  `PlayerHelper.saveWatchPosition` is unused. With a sync server every write is an HTTP call.
  Shorts are excluded on purpose.
- Speed/pitch: `J/helpers/YtSpeedRules.kt` (clamps, slider grid, `YtThrottle` 150 ms in
  `PlaybackOptionsSheet`; Material Slider throws for values off its step grid). Speed per channel:
  `J/helpers/YtChannelSpeed.kt` (pref `yt_channel_speeds`), applied in
  `OnlinePlayerService.applyChannelSpeed`, list in `J/ui/preferences/YtChannelSpeedsPreference.kt`.
- Loudness: pure DSP `J/helpers/YtLoudnessMeter.kt` (BS.1770 gated), `J/helpers/YtPeakLimiter.kt`
  (look-ahead, −1 dBTP), `J/helpers/YtLeveller.kt`; media3 glue `J/helpers/YtLoudness.kt` (prefs
  `yt_loud*`, processor after Sonic). Set per-format state in `onFlush`, not `onConfigure`;
  `isActive` is fixed per configure, so switching off takes effect at the next video. The limiter
  tail goes out once per end of stream (`tailSent`, Pitfall P10; test `YtLoudnessDrainTest`).
  NewPipe exposes no loudness value.
- Music: `J/util/YtMusicRules.kt` (also used by `YtFeedEngine.isMusic`),
  `J/helpers/YtMusicPlayback.kt` (prefs `yt_music_audio_background`, `yt_music_from_start`);
  `OnlinePlayerService.configurePlayer` skips the watch-position restore for music.
- Battery: pure `J/helpers/YtBatteryRules.kt` (cap hysteresis, crossings, vibration tables,
  colours `YtBatteryCues`), prefs/receivers `J/helpers/YtBattery.kt` (`yt_battery_*`). Quality cap in
  the service module `J/services/YtBatteryQualityModule.kt` via `YtBatteryCapWatch` (in
  `YtBattery.kt`: battery, power saver and `yt_battery_*` prefs, alive for the player's whole life,
  state read synchronously so the first SET_RESOLUTION is capped); a manual pick exempts only its
  own height (`YtBatteryCapRules.pickAfter/exempt`). The Shorts player has its own watch
  (`YtShortsPlayer.applyBatteryCap`). The quality sheet shows the cap
  (`Y/player/YtBatteryCapLabel.kt`). Android drops USAGE_NOTIFICATION vibration in battery saver
  and silent mode: `YtBatteryVibeRules` decides, and the cue then shows a stronger visual instead
  (no ALARM-usage workaround). Cue in the page module `Y/player/YtBatteryCueModule.kt` +
  `Y/player/YtBatteryCueView.kt` (scales the video frame, never the surface), vibration
  `Y/YtBatteryVibes.kt`. Preview dialog `Y/YtBatteryPreview.kt` (reuses YtBatteryCueView +
  YtBatteryVibes), pure timing/notes `J/helpers/YtBatteryPreviewRules.kt`.
- Floating player + sound wave: `Y/YtFloatingPlayer.kt` (TYPE_APPLICATION_OVERLAY window,
  `PlayerView.switchTargetView`, `R/layout/yt_floating_player.xml`), `Y/YtWaveView.kt` (CPU-drawn:
  GPU path programs stalled the render thread), pure wave shape `Y/YtWaveShape.kt`, analysis
  `J/helpers/YtAudioTap.kt` + `J/helpers/YtSpectrum.kt`; fallback `Y/YtPipVisualizer.kt`. Needs
  SYSTEM_ALERT_WINDOW; Android 15 locks it for APK installs ("restricted settings").
- Queue survives restarts: pure `J/util/YtQueuePersist.kt` (versioned JSON `YtSavedQueue` v1,
  trim to 500 items, resumeIndex, write debounce, end action, restore decision, join), store
  `J/util/YtQueueStore.kt` (`filesDir/yt_queue.json`, atomic tmp+rename on one background thread;
  watches `PlayingQueue.revision`, writes 500 ms after the last change / ≤ 3 s; flushes on service
  onDestroy, onTrimMemory, soft close, activity onStop; deleted ONLY by the queue sheet's "clear"
  or when the queue played to its end via `itemEnded`; an empty queue is never written), resume
  `Y/YtQueueResume.kt` (restore on process start / fresh activity only when PlayingQueue is empty
  and no service runs; never autoplays; home pill "Weiter: … · N" in `YtHomePills`; a normal start
  goes before the restored current item, `NavigationHelper` join hook). Positions come from the
  position ledger, not this file. `YtMiniRestore` uses the store's copy (one source of truth).
  `AbstractPlayerService` clears the queue only on a service's FIRST onDestroy and only if no newer
  service runs (Android calls onDestroy twice). Limit: starting a download replaces a waiting
  restored online queue (online/offline never mix in one queue).

## Home, feed, search, shorts

> Tabs and screens, feed engine and rules, cards, watched marks, titles, search, Shorts.

- Homes: `Y/*Home.kt` (one per design), data dispatch `Y/YtHomeRound2.kt`, `Y/YtHome.kt`, shared
  kit `Y/YtHomeKit.kt` (`YtHomeData`, `rememberYtVisible`, item motion, durations/views),
  discovery when subscriptions are thin `Y/YtDiscovery.kt`, Kiesel's discover screen
  `Y/KieselDiscover.kt`, pull to refresh per design `Y/YtRefresh.kt` (`YtRefreshBox`).
- Other tabs: Live `Y/YtLive.kt`; After's "Räume" `Y/YtRooms.kt` + `Y/AfterRooms.kt`; Abos tab screen
  `Y/YtSubscriptions.kt`; Shorts tab grid `Y/YtShorts.kt`; personal area "Du" `Y/YtLibrary.kt`,
  `Y/YouTubeLibrary.kt` (`YouTubeLibraryScreen`, continue watching), `Y/YtLibraryDesigns.kt`
  (per-design screens, `YtScreenSurface`).
- Feed engine `Y/feed/`: `YtFeed` (sources and extras, `loadTopics`), `YtFeedEngine` (pure ranking, `YtConsumptionRanker` (reversible watch-habit ranking),
  `passes`, `rank`, `isMusic`), `YtFeedRules` (JSON pref `yt_feed_rules`, incl. `hideSeen` and
  `YtFeedPersonal.feedTopics`), `YtFeedFresh` (seen-on-top memory `yt_feed_seen`), `YtTimeBox` +
  `YtSession` (time box), intents. Sheet ("Feed-Regler") `Y/YtFeedSheet.kt`, its buttons
  `Y/YtFeedButtons.kt`; intent chooser `Y/YtIntentChooser.kt`, when it opens `Y/YtIntentTrigger.kt`
  (pref `yt_intent_ask`); time box UI `Y/YtTimeBoxUi.kt`, end card `Y/YtTimeUp.kt`.
- Feed topics: `YtFeedTopic` in `YtFeedPersonal.feedTopics` (same `yt_feed_rules` JSON; holds for
  all intents), session rule `Y/feed/YtFeedTopicsSession.kt` (30 min away), fetch
  `YtFeed.loadTopics` via `searchVideos`, mixing `YtFeedTopics.mix` (share accumulator, spread,
  dedup) inside `YtFeedEngine.rank`, keyword scorer `Y/feed/YtFeedTopicsWords.kt`, card chip in
  `ytSeenTop` (`Y/YtTopicChip.kt`), suggestion pill `Y/YtTopicSuggest.kt` (from `YtWatch.attach`,
  after 10 s played, 2nd video per topic per session). The old `YtTopic` searches are called
  "Suchen" in the strings only.
- Subscriptions: `J/repo/YtFeedFlight.kt` (one network refresh at a time; a caller joins only a
  refresh of the same channels, another one waits for its turn); `J/repo/YtFeedStamp.kt` (a refresh
  counts as fresh only when it asked for all channels and at most a quarter failed);
  `LocalFeedRepository` refreshes when older than 3 h with 8 channels at a time;
  `SubscriptionsViewModel.feedLoading` drives the spinner (Pitfall P6). Order of "Alle":
  `Y/feed/YtSubsOrder.kt`. Channel groups are saved by `J/repo/YtGroupEdit.kt` (compares with what is
  stored; on the phone the group's name is its id and `createSubscriptionGroup` replaces), their order
  by `UserDataRepository.orderSubscriptionGroups` (the sync server has none).
- Cards: swipe `Y/YtCardSwipe.kt` claims the finger in its own loop; rules
  `Y/feed/YtSwipePhysics.kt` (`claim` needs |dx| ≥ 2·|dy|, `drifted` > 24 dp or steeper than 30°,
  `steepRelease`; Pitfall P7). Swipe tuning: `Y/feed/YtSwipeTuning.kt`, `YtSwipeCalibration.kt`,
  `YtSwipeCalibrationScreen.kt`, `YtSwipeSettings.kt` (keys `yt_swipe_*`). Drag `Y/YtCardDrag.kt`
  (`held` = set of tokens), magnifier drag `Y/YtSearchDrag.kt`, pure drop rules
  `Y/feed/YtDragRules.kt`, undo `Y/YtUndoPill.kt`, hold menu `Y/YtQuickSheet.kt`.
  Two fingers: `ytSeveral()` / `ytSoleLongPress()` (in `YtCardDrag.kt`) make swipe, hold, drag and
  the search lens step aside as soon as a second finger is down, so the news pinch never commits
  a card action.
- Hidden videos and paused channels: `J/helpers/YtHidden.kt`, `J/helpers/YtChannelPause.kt`, pure
  `Y/feed/YtHideRules.kt` (`YtHiddenRules`, `YtPauseRules`, `YtVisibility`), settings list
  `Y/feed/YtHomePreferences.kt`. Hide watched: `Y/feed/YtSeenHide.kt`, flag `hideSeen`, checked in
  `YtFeedEngine.passes` and `rememberYtVisible`.
- Dead subscriptions (no upload > 1 year): pure `Y/feed/YtDeadSubsRules.kt` (threshold, verdict,
  sort, 7-day check cache), runner `J/helpers/YtDeadSubs.kt` (channels in the cached feed count as
  alive; others via RSS, 3 at a time with 200–600 ms jitter, channel page only if RSS fails; cache
  pref `yt_dead_subs_checks`; unsubscribe/undo through `SubscriptionHelper`), settings row and
  dialogs `Y/feed/YtDeadSubsPreference.kt` (key `yt_dead_subs` in `R/xml/yt_r12_d_prefs.xml`).
- Watched marks: `Y/YtSeen.kt` (one shared `WatchPositionDao.observeAll()` flow plus the seen
  ledger's entries, the mark is `YtSeenRules.markOf`; `Modifier.ytSeen`
  dim + badge, pref `yt_seen_marks`; `ytSeenTop` = bar + time-left pill, a Modifier.Node placed on
  the thumbnail Box AFTER its children, grow animated in the node, read in draw only; Pitfall P12),
  rules `Y/feed/YtSeenMark.kt` (`left`, `pickFit` for small thumbnails). Held cards `Y/YtHeld.kt`:
  `YtHeldToken` per card instance, `ytHeldScope(token)` on the card root (found by ancestor
  lookup), `ytHeldMark()` for cards without the drag gesture (never consumes), `ytHeldFade()` for
  chips/play buttons; pure `YtHeldSet`.
- Text on cards: upload age `Y/YtAge.kt` (pure, tested); counts `Y/YtCount.kt` (pure, tested, used
  by `formatShort()` and `TextUtils.formatViewsString`); titles pure `J/util/YtTitleCalm.kt`,
  display only via `Y/YtTitles.kt` (`StreamItem.ytTitle`, LRU), prefs `yt_title_case`,
  `yt_title_marks` (mini players still show the raw title).
- Search `Y/search/`: entry layer over the screen `YtSearchEntry` (`YtSearchSession`, pref
  "Eigene Suche je Design" in `R/xml/yt_r12_search_prefs.xml`), UI per design `YtSearchUi`
  (`YtSearchLayer`), data `YtSearchData`, rules `YtSearchRules`, inks per design `YtSearchInks`
  (`YtSearchKind`), watched marks in results `YtSeenRow`. Morph `Y/YtSearchMorph.kt`. Submitting goes
  through `YtChrome.searchFor` (same path as the toolbar).
- Shorts view `Y/shorts/`: own ExoPlayer on a TextureView, not the service (`YtShortsPlayer`); pager
  `YtShortsView` + `YtShortsScreen`, hidden timeline `YtShortsTimeline`, pure rules `YtShortsMath`
  (autoscroll, scrub), look per design `YtShortsLook` + `YtShortsStyle`, what a short plays
  `YtShortsSource`, settings `YtShortsPrefs` (`R/xml/yt_r12_shorts_prefs.xml`).
- News overlay `Y/news/` (stage 1 of 4; all designs with a Compose home, not STANDARD): pinch
  apart on the home root opens a card pager. Model `YtNewsModel` (`YtNewsItem`, `YtNewsCard` with
  `Single`; stage 3 adds `Story`), sources `YtNewsMerge` (pure: news-channel + topic videos from the
  feed cache and `YtFeed.topicVideo`, no Shorts/live, ≤ 7 days, never-words, dedup, caps 5 per
  channel / 30 total), card text `YtNewsText` (pure description cleaning), gesture rules
  `YtNewsGestureRules` (pure, thresholds in `Spec`), channel rules `YtNewsChannelRules` and store
  `YtNewsChannels` (pref `yt_news_channels`; auto-marks "News & Politics" via `noteWatched` from
  `YtWatch`; mark/unmark in `YtQuickSheet` and `YtFeedSheet`), shared state + `YtNewsSource` in
  `YtNews` (deck frozen while open, hint pref `yt_news_hint_seen`), pinch `YtNewsGestures`
  (`Modifier.ytNewsPinch`, Initial pass, consumes only after claim, resets in `finally`, P2), home
  hook + hint pill `YtNewsHome`, overlay `YtNewsLayer` (activity layer at 23.5 dp like
  `YtTimeUpLayer`, touch only while `layerUp`). Attached in `Y/YtHome.kt`.
- News stage 2 (grow out of the card, depth, haptics): `Y/YtCardFrames.kt` (registry of on-screen
  card roots; every `ytHeldScope` node registers on attach; `at(point…)` picks the card at pinch
  claim; the lent card records into a `GraphicsLayer` on API 29+ that `YtNewsLayer` draws, and hides
  on the home while shown), pure motion `YtNewsMotion` (window rect card→full, return-into-card rule,
  page depth, parallax, tilt, home sink/blur/scrim), haptics `YtNewsTextures` (`YtNewsHaptic` ×
  every `YtDesign`, checked in `YtDesignRegistryTest`). Home blur API 31+ on non-weak phones
  (`FrequencyDeviceProbe`); motion switch off = no depth/parallax.
- News stage 3 (stories): pure clustering `YtNewsStory` (folded title words, stop words, light
  stemmer, IDF, 48 h window, ≥ 2 shared words, key `story:<oldest id>`), user edits
  `YtNewsStoryEdits` (links/apart, 8 days), seen list `YtNewsSeen` (per video id, 8 days), store
  `YtNewsStories` (prefs `yt_news_story_edits`, `yt_news_seen`; `showing` deck), UI `YtNewsStoryPage`
  (`YtNewsStoryBlock` timeline, `YtNewsStoryMenu` ⋮ merge/split). `YtNewsDeck.cards` groups `items`
  with the current edits; `YtNewsMerge.cards` is test-only now. Hooks in `YtNewsLayer`: SideEffect
  `showing`, menu in `Header`, story block in `NewsCardPage`.
- News stage 4 (cited summaries, opt-in key): pure captions/transcript `YtNewsTranscript`
  (TTML/VTT/SRT, track pick, `[m:ss]` document with offset→second index), pure model
  `YtNewsSummaryModel` (citations→statements, cache rules), API `YtNewsSummaryApi` (official Java SDK
  `anthropic-java`, model in `MODEL`, effort low, server-side fallbacks, citations on a text
  document, typed errors; key test via models API), runner + disk cache `YtNewsSummary`
  (`cacheDir/yt_newssum`, 7 days, one request, cancelled on close; `summarizeStory` ready for story
  pages), key store `YtNewsSummaryKey` (Keystore AES/GCM, own prefs file yt_newssum, excluded from
  backups, Diagnose shows set/not set only, `YtCrashText.scrub` masks `sk-ant-`), UI
  `YtNewsSummaryUi` (block replaces the description box in `NewsCardPage`; statements play from the
  cited second), settings row `YtNewsSummaryKeyPreference` (`R/xml/yt_r28_newssum_prefs.xml`, in
  `YtInteractionSettings`). Network only on tapping "Kurzfassung"; R8 needs
  `-dontwarn com.google.auto.value.AutoValue`.
- News summary providers: interface + registry `YtNewsSummaryProvider` (`YtNewsProviders`: key
  prefix check, `usable`, cache scope = provider + model (+ host), shared `quoted`; `YtNewsAnthropic`
  wraps `YtNewsSummaryApi`, native citations). Others use quote verification `YtNewsQuotes` (pure:
  German prompts, strict JSON schema `{statements:[{text,line,quote,video?}]}`, quote must match the
  cited line ±2 with fuzzy tolerance, < 2 verified ⇒ description fallback) over one OkHttp client
  `YtNewsHttp` (no logging, error mapping incl. quota vs rate limit, address rule HTTPS or private
  LAN): OpenAI Responses API `YtNewsOpenAi` (`store:false`), Gemini `YtNewsGemini`
  (`x-goog-api-key`, `responseJsonSchema`), Mistral and "OpenAI-kompatibel" `YtNewsChatCompletions`
  (schema → json_object → plain retry). `YtNewsSummaryKey` stores provider, one Keystore-encrypted
  key per provider (old Anthropic key name `api_key` kept), model and address in `yt_newssum`.
  Default models are constants per provider and come from web-search summaries (unverified by a
  real call); the user can override the model in settings.

## Sound, Frequency, Synthwave

> Sound engine and the two sound-reactive designs.

- Sound engine: contract `Y/sound/YtSound.kt` (`YtSoundFrame` level/bass/mid/high/punch/playing,
  `YtSound.frame` read in draw/layout only, `setReactive`). Analysis in `YtAudioTap` (shares the
  wave's FFT, runs while `soundListening`), features `J/helpers/YtSoundFeatures.kt` (K-weighted
  level, adaptive ranges, spectral-flux onset, silence gate), main-thread `Y/sound/YtSoundEngine.kt`
  (Choreographer, heard-moment sync via `leadMs`/`startOf`, idle when paused/background/motion
  off, half rate in power saver), shaping `Y/sound/YtSoundShaping.kt` (envelopes, punch budget
  330 ms, `YtSwingGuard` ≤ 3 swings/s), player hook `J/services/YtSoundModule.kt`.
- Two channels: fast motion `YtSound.motion` / `YtSound.bands` (unguarded: size, bounce, morph,
  rays) vs the guarded `YtSound.frame` (brightness: glow, veils, aura, time bar colour).
- Frequency (`YtDesign.FREQUENCY`): palette `YtPalettes.Frequency`, `YtSignature.FREQUENCY`,
  `Y/FrequencyHome.kt`, `Y/FrequencyChrome.kt` (logo), `Y/FrequencyTimeBar.kt`,
  `Y/mini/YtMiniFrequency*.kt`, pulse `Y/FrequencyPulse.kt` (+ pure `Y/FrequencyPulseMath.kt`,
  slew-limited; generalised for both sound designs: `FrequencyDeviceProbe`, `YtHoldWhileStarted`).
  Pure maths `Y/FrequencyMotion.kt` (stretch, kick detector, spring, sweeps ≥ 0.45 s apart, morph,
  tiers, `barLevel`), visuals `Y/FrequencyVisuals.kt` (backdrop blobs: RuntimeShader on 33+,
  gradients below; header spectrum; nav edge wave). Tiers `FrequencyTiers.pick` (HIGH/MID/LOW,
  re-read every 5 s). Diagnose shows live "Sound" and "Frequency" lines. Watch action buttons have
  no tap ripple here.
- Subscribe pill equalizer: `Y/FrequencyPillBars.kt` (pure geometry, rest arch, band → bar via
  `FrequencyMotion.barLevel`, contrast-safe alpha 0.16 on coral), hooked in `FrequencySubscribe`
  (`YtWatchDesigns`) between fill and label; heights only, alpha constant.
- Synthwave (`YtDesign.SYNTHWAVE`, `soundReactive` like Frequency): palette `YtPalettes.Synthwave`,
  scene `Y/SynthwaveScene.kt` (Canvas, draw phase, own graphicsLayers; stars, striped sun, halo,
  ridges, perspective floor, haze, palms, parallax ≤ 40 dp), maths `Y/SynthwaveMath.kt`
  (`SynthwaveTiers` reuses FrequencyTiers; palms `palms`/`palm`: edge bands ≤ 27 % width, never
  within 0.6 sun radii, own layer each, sway ≤ 1.2°), `Y/SynthwaveChrome.kt`, `Y/SynthwaveHome.kt`
  (home headline is the first list item, no sun-reveal spacer), `Y/mini/YtMiniSynthwave*.kt`, font
  Audiowide (OFL, `fonts/`). Text over the scene: glass cards on home, `TAB_VEIL` 0.86 on
  Du/Abos/Shorts.
- Music mode for the other designs: not built (see `docs/ROADMAP.md`); the engine above is ready
  for it.

- Ambilight `Y/ambilight/` (off by default, prefs `yt_ambilight`, `_intensity`, `_chrome`, `_bars`,
  `_beat`): pure `YtAmbilightMath` (letterbox, 8 edge zones in linear light, Oklab smoothing
  `YtAmbilightSmoother`, scene cuts, contrast guard via `YtContrast`) and `YtAmbilightRules` (rates,
  visibility, beat, fallback, per-design `YtAmbilightProfile`); `YtAmbilightPrefs`;
  `YtAmbilightSampler` (PixelCopy on its own thread, reused bitmap); `YtAmbilightFallback`
  (storyboard still, thumbnail); engine `YtAmbilight` (glide ~30 Hz, docked 20 Hz, beat from the
  sound engine ≤ +25 % through the flash guard, power saver/thermal stop, Diagnose);
  `YtAmbilightPaint` (one tinted blob bitmap), `YtAmbilightViews` (player background bars,
  `YtAmbilightLayer` overlay that never takes touches); page module `YtAmbilightModule`. Hook:
  `YtEdgeScrollView.under` draws below the page content.

## Account, update, settings, diagnostics

> Sign-in, in-app update and release notes, settings screens, guide, crash report, storage, security.

- Playback with the account: `J/util/NewPipeDownloaderImpl.kt` adds the signed-in session's cookies
  to youtube.com requests (rule `J/util/YtAccountCookies.kt`; merged with the extractor's consent
  cookie; decrypted at most once a minute; never to googlevideo).
- Sign-in `J/ui/activities/YtSignInActivity.kt`; account `Y/account/` (`YtAccount` state, sheet
  behind every profile button `YtAccountSheet`, import + Takeout `YtImport`, InnerTube calls
  `YtInnerTube`); session AES-encrypted, excluded from backups (`R/xml/yt_backup_rules.xml`,
  `R/xml/yt_data_extraction_rules.xml`). Details `docs/KONTO.md`.
- In-app update: `J/util/UpdateChecker.kt` (offers only a higher build number), `J/util/YtSelfUpdater.kt`
  (download to cache, size + SHA-256 + signer check, PackageInstaller session; `holdsApk()`),
  dialog `R/layout/dialog_yt_update.xml` (while it is up: playback paused and the app behind
  bloomed, `Y/bloom/YtUpdateBloom.kt`: hooks in `UpdateAvailableDialog` onStart/onStop/onDismiss/
  onDestroy; the controller comes from `YtBloomModule` and `AudioPlayerFragment` through `attach`,
  held weakly; PixelCopy of the window plus the video SurfaceView at 1/8 scale, maths
  `Y/bloom/YtBloomMath.kt` on a worker thread, an ImageView on the decor view under the dialog
  window), rules `J/util/YtUpdateRules.kt`:
  `installVerdict` treats FAILURE/BLOCKED/TIMEOUT as unsure ("Wird installiert…"); `nextStep`
  decides done / confirm / retry (`MAX_AUTO_RETRIES` = 2, fresh session with the kept, verified
  `cache/update/update.apk`) / system installer (`ACTION_VIEW` via `${applicationId}.fileprovider`,
  path `update/`) / declined / failed. Sessions use `USER_ACTION_REQUIRED` (with
  `USER_ACTION_NOT_REQUIRED` Play Protect scanned outside any dialog and ended the session as
  "aborted"). The last result is kept in prefs `yt_self_updater/last_result`.
  `J/receivers/YtUpdateReceiver.kt` (MY_PACKAGE_REPLACED) only posts a notification (an OEM
  security app killed a background relaunch). Play Protect warnings come from sideloading, not
  from removable code.
- Releases: GitHub `Tra1c0/YT-App`, tag `build-N`, asset `YT-32.1-yt.N.apk`. Release notes:
  `release-notes/next.md` (German) → `scripts/release-body.sh` in CI → release body (notes, marker
  `<!-- yt-details -->`, technical lines) → `UpdateChecker` fetches the bodies of builds
  (installed, offered], max 10, via `ExternalApi.getReleaseByTag`; pure parsing
  `J/util/YtReleaseNotes.kt`, rendering `Y/YtNotesText.kt`, scroll cap `Y/YtMaxHeightScrollView.kt`.
- Guide ("Anleitung"): content as data in `Y/YtGuide.kt` (sections → items, string ids, path
  text, target; stable keys, meant for the later first-start screen), pure filter/grouping
  `Y/YtGuideRules.kt`, screen `Y/YtGuideFragment.kt` (`R/layout/yt_guide_fragment.xml`) in
  `nav_settings` (`ytGuide`), strings `yt_strings_guide.xml`. Items may carry a preference key
  (`setting`): passed as fragment arg `yt_jump_key`, consumed once in
  `BasePreferenceFragment.onViewCreated` → `Y/YtSettingJumpUi.kt` (scroll to centre, overlay pulse;
  pure `Y/YtSettingJump.kt`; a test checks every key exists in `res/xml`).
- Crash report: upstream `J/util/ExceptionHandler.kt` calls `J/util/YtCrashLog.kt` (`record`) first
  (files in `filesDir/yt_crash/`, newest 3, `new` marker); pure text/scrub/truncate
  `J/util/YtCrashText.kt`. Dialogs (crash on next start, Settings → Diagnose) in
  `Y/YtDiagnosisUi.kt`, text in `J/util/YtDiagnosis.kt`. Showing the YT crash dialog clears
  upstream `error_log` (no double dialog).
- Old YT installation files (section of the storage page): pure `J/util/YtApkCleanRules.kt` (name
  pre-filter, build from version code, verdict OLD/CURRENT/NEWER…, zip central-directory peek,
  installed-app kinds), `J/util/YtApkClean.kt` (scan cache/update, Download, Documents, browser and
  Telegram folders, MediaStore; identity via `getPackageArchiveInfo` package + signer; delete by
  path → MediaStore → `createDeleteRequest`; `ACTION_DELETE` for old installed builds; quiet
  start-of-build clean-up from `YtActivityHooks.onCreate`), View section `Y/YtApkCleanUi.kt`.
  Manifest: storage permissions ≤ API 29, `MANAGE_EXTERNAL_STORAGE` (asked only on tap),
  `REQUEST_DELETE_PACKAGES`, `<queries>` (LibreTube packages + youtube.com VIEW intent).
- Storage rows for the big stores (round 38): Archiv (opens its settings through
  `SettingsActivity.REDIRECT_TO_YT_ARCHIVE`), SSI-Modell, SSI-Index (clear + VACUUM), Eigene Designs.
  The backup rules exclude `yt_ssi/model/`, `yt_ssi/bench/`, `yt_ssi.db*` and `yt_crash/` (Android's
  25 MB backup quota); researches, themes and the risk file stay in the backup.
- Storage page: pure `J/util/YtStorageRules.kt`, `J/util/YtStorage.kt`, dialog `Y/YtStorageUi.kt`.
  Image cache via Coil's `diskCache.clear()`, WebView via `clearCache(true)` (cookies and
  `app_webview` never touched); `YtSelfUpdater.holdsApk()` protects a running update. LibreTube has
  no media or HTTP disk cache.
- Update notification: periodic WorkManager job `J/workers/YtUpdateCheckWorker.kt` (unique name
  `YtUpdateCheck`, network + battery-not-low, 3/6/12/24 h, default 6 h; scheduled on every app
  start, KEEP unless the stored interval differs → UPDATE; off cancels it). Same check as the dialog
  via `UpdateChecker.newerRelease()` / `installedBuild()`. Android side `J/util/YtUpdateNotifier.kt`
  (channel `yt_update_available` "App-Updates", one notification per build, notified only once
  posted, tap/"Jetzt laden" → MainActivity re-checks and shows `UpdateAvailableDialog`, Diagnose
  line), pure rules `J/util/YtUpdateNotifyRules.kt`, settings binding
  `J/ui/preferences/YtUpdateNotifyPrefs.kt` (switch `yt_update_notify`, interval, "allow" row with
  the POST_NOTIFICATIONS request / system-page fallback). A build shown in the in-app dialog counts
  as notified. Guide target `YtGuideTarget.SETTINGS` opens MainSettings on top.
- Update push and watch: UnifiedPush connector (`org.unifiedpush.android:connector`, its JVM tink
  swapped for `tink-android` to avoid protobuf-java vs javalite), `J/util/YtPush.kt` (register /
  re-register every 6 h, endpoint stored outside backups, masked in `YtCrashText`, Diagnose shows
  registered or not), `J/services/YtPushService.kt` (connector `PushService`, not exported), pure
  `J/util/YtPushRules.kt` (message `{"event":"started|published","build":N}` ≤ 512 chars; a push is
  only a trigger, the normal `UpdateChecker` check decides; ≥ 30 s apart, ≤ 10/h). Watch mode
  `J/util/YtUpdateWatch.kt` + pure `J/util/YtUpdateWatchRules.kt` (one-time work `YtUpdateWatch`
  at +12/16/20/30/45 min from the run start; started by a "started" push, a check that finds
  nothing, or app start via `YtUpdateProbe`, ≤ 1 Actions request per 10 min;
  `ExternalApi.getBuildRuns`, model `J/obj/update/YtWorkflowRuns.kt`). Channels
  `J/util/YtNotifyChannels.kt` ("YT-Updates" `yt_update_available` vs LibreTube's "Neue Videos"
  `notification_worker`). Settings → Benachrichtigungen holds both groups (guide target
  `NOTIFICATIONS`). CI `build.yml` posts "started" and "published" to secret `YT_PUSH_URL`
  (main only, never fails the build).
- Archive of vanished videos (round 31, off by default; Settings → Archiv): contract
  `Y/archive/YtArchiveContract.kt` (tiers TEXT/AUDIO/VIDEO, candidate, `YtRiskScore`,
  `YtArchiveFiles` layout under `filesDir/yt_archive/<id>/`, parts registry `YtArchiveParts`).
  - Core in `Y/archive/`: `YtArchiveMeta` (meta.json, chapters `{start ms, title}`), pure
    `YtArchiveRules` (capacity steps 5 MB–15 GB, plan, fall-back VIDEO→AUDIO→TEXT→drop, hard cap =
    budget + ¼ (50 MB–1 GB) for high risk, retries 1/2/4/8 days) and `YtArchiveThrottle` (per run
    15 text / 6 media / 3 urgent / 5 checks, 20 media a day, 2–8 s jitter, bot check or 429 → pause
    6 h doubling to 48 h, 8 min per run), `YtArchiveStore` (lazy index, atomic writes, zip export),
    `YtArchiveText` (transcript gz JSON lines, script reader), `YtArchivePrefs` (keys
    `yt_archive_enabled`, `_capacity_mb`, `_top`, `_notify_risk`, `_auto_script`, `_ai_risk`),
    `YtArchiveFetcher` (NewPipe streams, `YtNewsCaptions.pick`, storyboards, LibreTube ranged/SABR
    download providers), `YtArchiveRunner` (modes text/media/urgent/check/now; high-risk audio is
    analysed at once), `YtArchive` (glue: schedule, `onVanished` from `YtStreamFailure.forget`,
    vanish confirmed by oEmbed before `observe(true)`, notification channel `yt_archive`, kept-copy
    lookup incl. LibreTube downloads, Diagnose), `YtArchiveUi` (sizes, badge text, reading dialog,
    export). Worker `J/workers/YtArchiveWorker.kt` (jobs `YtArchiveText` 6 h any network,
    `YtArchiveMedia` 6 h unmetered + charging, one-off `YtArchiveUrgent`/`Check`/`Now`). Settings
    `J/ui/preferences/YtArchiveSettings.kt` (`R/xml/yt_r31_archive_settings.xml`), slider
    `J/ui/preferences/YtArchiveCapacityPreference.kt`, player `J/ui/activities/YtArchivePlayerActivity.kt`
    (144p + audio merged, or storyboard stills). Badge in `YtStreamErrorModule`; hold-menu row in
    `YtQuickSheet`.
  - Round 38: runs are single-flight through `YtFetchGate`, throttle updates are atomic
    (`YtArchive.updateThrottle`); pure `Y/archive/YtArchiveRetryRules.kt` retries half-saved text
    entries (at most 3 times, a day apart); the lists load 150 entries at a time ("Mehr laden").
  - Risk estimator `Y/archive/risk/`: pure `YtRiskText` (tokens, cold-start keywords), `YtRiskModel`
    (global Beta 0.5/30, channel Beta-Binomial strength 20, shrunk word rates, keyword weights
    fading with labels, optional AI term, high ≥ 0.35, reason text, decay half-life 180 d, caps),
    `YtRiskAiRules` + `YtRiskEngine` (batches of 25, 4 requests a day, asked once per video),
    `YtRiskAiClient` (completion over the news-summary provider, key and model), Android side
    `YtArchiveRisk` (`install()`, file `filesDir/yt_archive_risk.json`, `describe()`).
  - Script `Y/archive/script/`: format `YtArchiveScript` (script.json v1), `YtScriptInput`,
    fuzzy check `YtScriptCheck` (≥ 85 % words from the source, names only if said), `YtScriptDialogue`
    (chunks of 9000 chars, repair, plain fallback), text requests `YtScriptTextAis`, audio
    `YtScriptAudio` + `YtScriptAudioAis` (OpenAI diarized transcription, Gemini inline/Files API,
    Mistral Voxtral diarize; endpoints from search summaries, untested live), caps `YtScriptLedger`
    (20 text / 5 audio a day, one script per video, no audio > 3 h), `YtScriptMaker`, Android side
    `YtArchiveScripts` (`register()`, `diagnosis()`). No voice data is stored.
- SSI search (stage SSI-1, see `docs/ETAPPEN.md`), package `Y/ssi/`: own DB `databases/yt_ssi.db`
  (`YtSsiDb`: videos, passages, vectors, AI cache; FTS4 with BM25 from `matchinfo`), model types
  `YtSsiModel`, `YtSsiText` (folding), `YtSsiCaptions` (json3 word timings via `fmt=json3`, TTML
  fallback, archive lines), `YtSsiSegmenter`, `YtSsiIntent` (rules: quote, time, channel,
  exclusions, language; later-phase intents flagged), `YtSsiFusion` (BM25, RRF, constraints),
  `YtSsiRanker`, `YtSsiVectors` (int8, top-K), `YtSsiTokenizer` (Unigram from tokenizer.json),
  `YtSsiEmbedder` (ONNX Runtime, multilingual-e5-small int8; arm64 only, telemetry provider removed),
  `YtSsiModels` (download to `filesDir/yt_ssi/model/`; checksum from the hub's file listing via pure
  `YtSsiHfChecksum`: LFS SHA-256 or git blob SHA-1 — never the storage server's ETag, which is a
  storage hash; not pinned yet; Diagnose shows the last check),
  `YtSsiIndexer`, `YtSsi` (glue, `YtSsiWorker`, Diagnose "SSI"), `YtSsiSearch` (Instant/Deep,
  progressive, cancellable, archive-style back-off), `YtSsiAiPlan` (Deep only, via
  `YtScriptTextAis`), `YtSsiPlayRules`, `YtSsiPrefs`, service module `YtSsiClipModule` (clip
  sequence via the time box's end points), `YtSsiVoice`, screen `YtSsiLayer` (icon in
  `YtSearchUi`; STANDARD has no entry yet), settings `YtSsiSettings` (`R/xml/yt_r33_ssi_settings.xml`).
  Stage SSI-2: pure `YtSsiRerank` (AI re-rank of the top 20 in Deep, strict JSON, only sent ids,
  cached, 1 per search / 40 a day), `YtSsiSemanticSegmenter` (topic borders from sentence vectors;
  DB v2 column `docs.seg`, re-cut in the background job), `YtSsiBoundary` (checked statement span,
  qualifier sentence within 8 s), `YtSsiScores` (relevance band), `YtSsiLearning` (feedback table,
  bounded weights ×0.6–1.4, cut-off ±0.03, 30-day half-life), `YtSsiBenchmark` + `YtSsiBenchRunner`
  (in-app benchmark from imported examples, SSI-2 vs. SSI-1 way). DB v2 cannot be downgraded.
  Gap fixes: pure `YtSsiCharsMap` (SentencePiece precompiled charsmap; NFKC only without a map;
  vocab cache v2), `YtSsiCalibration` (cut-off sweep 0.72–0.84 on the user's examples, bounds
  0.70–0.86, prefs `calibrated_cut`), `YtSsiJson3Gate` (empty json3 → TTML for that video 14 days,
  back-off for the next videos, Diagnose counters); classic entry `YtSsiClassicEntry` (menu icon in
  STANDARD's search toolbar via `YtHeader.onMenuCreated`); vector scan suspend, 2 threads from
  8,000 rows, cancellable; Diagnose shows the last Instant latency.
  Stage SSI-3 (evidence): pure `YtSsiQuoteCheck`, `YtSsiStance` (`YtSsiStanceRules`: relations,
  strict JSON, hard rule: no verified quote ⇒ UNCERTAIN; "widerlegt mit Begründung" only with a
  separate verified reason sentence), `YtSsiSources` (origin clusters: vectors ≥ 0.93 or shingles,
  shared description links, linked videos, reuploads), `YtSsiChronology`, `YtSsiRoute` (intent →
  view), `YtSsiReport` (Markdown/JSON, links with &t=), `YtSsiResearch` (`filesDir/yt_ssi/research/`);
  Android `YtSsiStances` (batches of 6, cached in `ai` key `st|`, budgets per search/day) and views
  `YtSsiEvidenceUi` (Belege, Vergleich, Zeitleiste, Bericht, Recherchen).
  Round 38 (index health): `YtSsiArchiveCheck` (Instant no longer waits for the archive check; it runs
  afterwards, at most every 10 min), pure `YtSsiIndexRules` + `YtSsiEviction` (window
  `yt_ssi_window_days`, default 30; hard cap 250,000 passages; protected: rated, saved, benchmark,
  vanished, watched; DB v3 `docs.state` tombstones so evicted videos are not indexed again),
  `YtSsiChain` (follow-up runs `YtSsiChain0/1` while charging, cool and a backlog remains). Local work
  per run: eviction, vectorless videos newest first (cut by meaning + embed in one pass), remaining
  passages, old re-cuts last; 9 min budget. Vectors are released after 5 min idle and on onTrimMemory.
  Benchmark harness `T/ui/yt/ssi/YtSsiBench.kt` (fixtures `app/src/test/resources/ssi/`, synthetic).
- Security: notes `docs/SICHERHEIT.md`; emulator-only switches guarded by `J/helpers/YtGuard.kt`.

## Build, CI, tests, docs system

> Local build, workflows, emulator checks, tests, the docs check.

- Local build: Android SDK at `/opt/android-sdk` (`local.properties` per worktree; a fresh
  container needs cmdline-tools with `platforms;android-36` and `build-tools;36.0.0`), network
  needs `dl.google.com` and `jitpack.io`. Compile (with `export ANDROID_HOME=/opt/android-sdk`):
  `./gradlew :app:compileReleaseKotlin --no-daemon -q --no-configuration-cache`. YT unit tests:
  `./gradlew :app:testReleaseUnitTest --no-daemon -q --no-configuration-cache --tests
  'com.github.libretube.ui.yt.*' --tests 'com.github.libretube.helpers.Yt*' --tests
  'com.github.libretube.services.Yt*' --tests 'com.github.libretube.util.Yt*'`; without `--tests`
  all of them run (about 30 s), which is what to do before a commit. Out of memory:
  add `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.daemon.jvmargs=-Xmx4g`. Maven Central sometimes
  answers 429: wait and retry. The release signing key exists only in the GitHub secret
  `YT_SIGNING`, so APKs for the phone come from CI.
- Tests live in `T/` (mirrors the packages); pure rules are kept free of Android so they run on
  the JVM.
- `.github/workflows/build.yml`: push to `main` → release `build-N` (latest); push to `r12/**` →
  pre-release `check-N-<sha>` (last three kept). Steps: docs check (fails only on `main`), string
  parity (`scripts/check-strings.sh`), YT unit tests (`helpers.Yt*`, `ui.yt.*`, `util.Yt*`, `services.Yt*`, `api.*`, `repo.*`, `player.*`,
  `extensions.*`), release APK,
  release body. Pushes that change only `**.md`, `scripts/**`, `fastlane/**`, `assets/**` build
  nothing; `.github/workflows/docs-check.yml` runs the docs check for those.
  A newer push to the same branch cancels a running build (its release never exists).
  GitHub Actions only run while the repo is public (private: billing blocks jobs).
- `.github/workflows/signing-key.yml` creates the signing key once; `scripts/apk-signer.py <apk>`
  prints an APK's signer.
- `.github/workflows/crash-check.yml` (manual): emulator check; inputs `build`, `design`, `target`
  (use `default`, the plain image is much lighter), `screens`, `test_video`, `gestures`, `pip`,
  `float`, `lock`, … Script `scripts/crash-check.sh`, gesture checks `scripts/gestures/*.sh`
  (helpers `lib.sh`; `a.sh`…`e.sh` per package, `search.sh`, `shorts.sh`), wave check
  `scripts/wave-check.py`, test video generated on demand via `ffmpeg` in `scripts/crash-check.sh`. Emulator-only test hooks:
  `app/src/debug/java/com/github/libretube/ui/yt/YtTestHooks.kt` reads the per-package debug
  `Yt*TestHooks.kt` (release builds use a no-op stub in `app/src/release/`); `Y/YtTestTag.kt` exposes test
  tags as resource-ids for uiautomator.
- Emulator behaviour: Glas/Frost compile GPU programs over the slow GL pipe on a cold start → ANR;
  the script keeps error dialogs on and presses "Wait" (reported as a warning). Online videos do
  not play there, use the test video. uiautomator dumps can hang on never-idle screens.
- Cheap audit (no model tokens): `bash scripts/audit.sh <out-dir>` runs Android Lint (release) and an
  R8 usage report in the current checkout and writes `summary.txt` through `scripts/audit_summary.py`
  (lint ids in YT files, unused YT resources, classes R8 dropped with many inlining false positives,
  preference keys nobody names, preferences read as another type than they are stored, and greps over
  ALL Kotlin files of the app: runBlocking, ignored missing streams, …). app/lint.xml ignores MissingTranslation for the yt_ string files
  (YT ships English and German only). Run it and an emulator check before reviewing code by hand.
- Docs system: `scripts/docs_sync.py` (stdlib Python; config `scripts/docs_sync.json`),
  `scripts/check-strings.sh`, git hook installer `scripts/install-hooks.sh`, session-start hook
  `.claude/hooks/session-start.sh` (registered in `.claude/settings.json`). Reusable,
  project-neutral template: `templates/ai-workflow/` (README there); its copies of the script, the
  hook installer and the session hook must stay identical to the repo's (the check enforces it).
  How to use it: `docs/HANDOFF.md` → How to work.

## Pitfalls

> Mistakes that happened more than once: check them in every review.

- **P1** Text colour from `palette.text*` on a surface of different brightness (3 times: intent
  chooser, quick sheet, Feed-Regler/account sheet). Palette text roles are made for `background`;
  words on any other surface take their colour from `Y/YtInk.kt` (`YtInk.on(palette, back)`,
  `LocalYtInk`, `ytSurfaceInk`) or `YtContrast`, aim 4.5:1. Test `T/ui/yt/YtSheetInkTest.kt`.
- **P2** Gesture state not reset on CANCEL/abort/detach (hold tiles stuck after the minimize drag).
  Every gesture needs a reset on cancel, on detach and when the parent takes the touch.
- **P3** MotionLayout copies constraints when attached: a recreate in front attaches at
  setContentView, so later constraint changes need `YtMotionAccess.takeViewsAgain`.
- **P4** MotionLayout: `setProgress` before attach is cached and applied as a jump in
  `onAttachedToWindow`; `transitionToStart()` before attach does nothing; keyframes are copied only
  on setup (re-apply the dock offset on bar changes).
- **P5** SurfaceView video cannot be masked, blurred or captured into a backdrop; draw shapes over
  it, and make those layers follow the picture's live bounds during drags (Formen cookie glitch).
- **P6** A Compose spinner keyed on an equal data-class list never stops.
- **P7** `awaitHorizontalTouchSlopOrCancellation` ignores the vertical part, so a child of a
  vertical list wins slanted scrolls (diagonal scrolls swiped cards).
- **P8** media3: an empty timeline between queue items drops the foreground service; Android 12+
  then refuses `startForegroundService` from the background (fix: `YtForegroundHold`).
- **P9** Google Sans has a very tall bounding box: the classic screens of Glas and Formen set
  `android:includeFontPadding=false`, otherwise lines are twice as tall.
- **P10** media3 audio processors: `queueEndOfStream` is called again on every pipeline pass while
  the stage before is ended; output for the end must be produced once (reset in `onFlush`), or the
  drain that every speed change runs never ends (sound gone, picture runs on).
- **P11** MainActivity handles rotation itself: a page that turned inside fullscreen must be
  rebuilt when fullscreen ends; cached geometry must be invalidated per configuration, not per size.
- **P12** Anything drawn on a thumbnail image sits under the Box's later children: draw overlays
  in a node placed after them.
- **P13** A `pointerInput` inside a mini player's `Under` composable takes the page's touches
  (tap, drag, minimize). Route touches through the host's finger signal (`scene.finger`) instead.
- **P14** Every YT home paints an opaque page background: the classic LibreTube screen stays
  underneath the Compose home (the own design had none, so the Trends grid and its toolbar showed
  through between the cards; emulator run of build 143).
- **P15** "Seen" is decided by `YtSeenLedger` / `YtSeenRules`, never by a card's duration or the
  watch position alone: the position falls back when a video is opened again, cards may carry no
  duration, and `DatabaseHelper.getWatchPosition` reads through the history row. A durable mark
  needs proof of playing (`YtSeenRules.played`), or a drag to the end marks a video for good.
- **P16** An error swallowed on the way looks like success: `?.use` on a stream that may be null,
  `runCatching` around background work, a time stamp set after a failed refresh. Say it or log it.
- **P17** `CancellationException` caught as an error lets a cancelled job go on: rethrow it before any
  `catch (e: Exception)` in a coroutine.
- **P18** A preference stored as text read with `getBoolean` always gives the default (data saver in
  `NotificationWorker`); `audit_summary.py` lists these as "PREF TYPES".
- **P19** Room `REPLACE` with a new object empties every column not set (channel groups lost their
  channels): load, change, update.
- **P20** YouTube's text for a blocked address ("temporarily blocked anonymous watch access") is no
  verdict about the video: never remove a video from the feed for it.

## File inventory

> Generated list of every YT Kotlin file by package.

<!-- gen:inventory -->
<details><summary>All YT Kotlin files by package (556 files; generated, do not edit)</summary>

- `J/api/` (2): YtDislikes, YtStreams
- `J/api/poToken/` (1): YtPoTokens
- `J/helpers/` (27): YtAppearanceOptions, YtAudioTap, YtBattery, YtBatteryPreviewRules,
  YtBatteryRules, YtBuilderMode, YtChannelPause, YtChannelSpeed, YtCommentMoments, YtConnectRules,
  YtDeadSubs, YtDesign, YtDesignDark, YtGuard, YtHidden, YtLeveller, YtLoudness, YtLoudnessMeter,
  YtMusicPlayback, YtNotes, YtPeakLimiter, YtSceneUnlock, YtSoundFeatures, YtSpectrum, YtSpeedRules,
  YtThemeRefresh, YtVideoColors
- `J/obj/update/` (1): YtWorkflowRuns
- `J/receivers/` (1): YtUpdateReceiver
- `J/repo/` (3): YtFeedFlight, YtFeedStamp, YtGroupEdit
- `J/services/` (16): YtBatteryQualityModule, YtDownloadQueue, YtLoopModule, YtOfflineAudio,
  YtPlayRecovery, YtPlaybackGuards, YtPositionLedger, YtPositionRules, YtPushService,
  YtResumeNotification, YtScrubModule, YtServiceModules, YtServiceSoftClose, YtSessionModule,
  YtSoundModule, YtStreamFailure
- `J/ui/activities/` (2): YtArchivePlayerActivity, YtSignInActivity
- `J/ui/preferences/` (5): YtArchiveCapacityPreference, YtArchiveSettings,
  YtChannelSpeedsPreference, YtInteractionSettings, YtUpdateNotifyPrefs
- `J/ui/views/` (2): YtBottomNavigationView, YtEdgeScrollView
- `J/util/` (34): YtAccountCookies, YtApkClean, YtApkCleanRules, YtAutoRetry, YtCrashLog,
  YtCrashText, YtDiagnosis, YtFetchGate, YtFetchGateRules, YtLatestJob, YtMusicRules,
  YtNetworkChanges, YtNotifyChannels, YtPush, YtPushRules, YtQueueEdit, YtQueuePersist,
  YtQueueStore, YtReleaseNotes, YtReloader, YtSeenLedger, YtSeenRules, YtSelfUpdater, YtStartGuard,
  YtStorage, YtStorageRules, YtStreamError, YtStreamsCache, YtTitleCalm, YtUpdateNotifier,
  YtUpdateNotifyRules, YtUpdateRules, YtUpdateWatch, YtUpdateWatchRules
- `J/workers/` (2): YtArchiveWorker, YtUpdateCheckWorker
- `Y/` (116): AfterHome, AfterRooms, ClayHome, EditorialHome, FrequencyChrome, FrequencyHome,
  FrequencyMotion, FrequencyPillBars, FrequencyPulse, FrequencyPulseMath, FrequencyTimeBar,
  FrequencyVisuals, FrostHome, GlassHome, KieselDiscover, KieselHome, MovoHome, MovoWatch, PopHome,
  ShapesHome, SideHome, SideWatch, SynthwaveChrome, SynthwaveHome, SynthwaveMath, SynthwaveScene,
  YouTubeHome, YouTubeLibrary, YouTubeWatch, YtActivityHooks, YtAge, YtApkCleanUi, YtBatteryPreview,
  YtBatteryVibes, YtCardDrag, YtCardFrames, YtCardSwipe, YtClassic, YtContrast, YtCount,
  YtDescriptionLinkRules, YtDescriptionLinks, YtDiagnosisUi, YtDiscovery, YtDock, YtDrag,
  YtFeedButtons, YtFeedSheet, YtFloatingPlayer, YtGestures, YtGuide, YtGuideFragment, YtGuideRules,
  YtHapticTexture, YtHaptics, YtHeader, YtHeld, YtHome, YtHomeKit, YtHomeRound2, YtImages, YtInk,
  YtIntentChooser, YtIntentTrigger, YtLibrary, YtLibraryDesigns, YtLiquidKit, YtLiquidNav, YtLive,
  YtMaxHeightScrollView, YtMiniPlayer, YtMotion, YtNavBar, YtNavDesigns, YtNavHold, YtNotesText,
  YtOverlays, YtPebbles, YtPipVisualizer, YtPlaybackClock, YtQueue, YtQueueResume, YtQuickSheet,
  YtRateHold, YtRatings, YtRefresh, YtRooms, YtSearchDrag, YtSearchMorph, YtSeen, YtSentiment,
  YtSettingJump, YtSettingJumpUi, YtShapes, YtShorts, YtSideFill, YtSideInsets, YtStorageUi,
  YtSubscriptions, YtSurfaces, YtTestTag, YtTheme, YtTiltSensor, YtTimeBoxUi, YtTimeUp, YtTitles,
  YtTopicChip, YtTopicSuggest, YtUndoPill, YtVibes, YtWatch, YtWatchDesigns, YtWatchEdge,
  YtWatchPages, YtWaveShape, YtWaveView
- `Y/account/` (4): YtAccount, YtAccountSheet, YtImport, YtInnerTube
- `Y/ambilight/` (9): YtAmbilight, YtAmbilightFallback, YtAmbilightMath, YtAmbilightModule,
  YtAmbilightPaint, YtAmbilightPrefs, YtAmbilightRules, YtAmbilightSampler, YtAmbilightViews
- `Y/archive/` (12): YtArchive, YtArchiveContract, YtArchiveFetcher, YtArchiveMeta, YtArchivePrefs,
  YtArchiveRetryRules, YtArchiveRules, YtArchiveRunner, YtArchiveStore, YtArchiveText,
  YtArchiveThrottle, YtArchiveUi
- `Y/archive/risk/` (6): YtArchiveRisk, YtRiskAiClient, YtRiskAiRules, YtRiskEngine, YtRiskModel,
  YtRiskText
- `Y/archive/script/` (10): YtArchiveScript, YtArchiveScripts, YtScriptAudio, YtScriptAudioAis,
  YtScriptCheck, YtScriptDialogue, YtScriptInput, YtScriptLedger, YtScriptMaker, YtScriptTextAis
- `Y/bloom/` (2): YtBloomMath, YtUpdateBloom
- `Y/builder/` (56): YtAnimControl, YtAnimEngine, YtAnimMath, YtAnimModel, YtAnimPanel,
  YtAnimPresets, YtAnimRuntime, YtAnimTimeline, YtAnimTimelineView, YtAnimValidate, YtBuilderActive,
  YtBuilderFonts, YtBuilderImages, YtBuilderInks, YtBuilderPaint, YtBuilderSafeMode,
  YtBuilderScreens, YtBuilderStore, YtColor, YtDocOps, YtEditorCanvas, YtEditorChecks, YtEditorDrag,
  YtEditorMetrics, YtEditorPanels, YtEditorState, YtFrameStats, YtHistory, YtImageImport,
  YtLayoutEngine, YtMorph, YtMotionPathEval, YtPathBoolean, YtPathGeom, YtPathOps, YtPenModel,
  YtPenTool, YtReorderAnim, YtResponsive, YtShapeGeom, YtSnap, YtStatePatchRule, YtTapArbiter,
  YtThemeCodec, YtThemeEditorActivity, YtThemeEditorPreference, YtThemeModel, YtThemeRender,
  YtThemeSeeds, YtThemeValidate, YtThemeZip, YtTokensResolver, YtVector, YtVectorEditor,
  YtVectorPanel, YtVectorRender
- `Y/feed/` (24): YtConsumptionRanker, YtDeadSubsPreference, YtDeadSubsRules, YtDragRules, YtFeed,
  YtFeedEngine, YtFeedFresh, YtFeedRules, YtFeedTopics, YtFeedTopicsSession, YtFeedTopicsWords,
  YtHideRules, YtHomePreferences, YtQueueRule, YtSeenHide, YtSeenMark, YtSession, YtSubsOrder,
  YtSwipeCalibration, YtSwipeCalibrationScreen, YtSwipePhysics, YtSwipeSettings, YtSwipeTuning,
  YtTimeBox
- `Y/liquid/` (4): DampedDragAnimation, InteractiveHighlight, LiquidGestures, YtViewBackdrop
- `Y/mini/` (84): YtBleedMath, YtDockMath, YtGlassLayout, YtGlassOver, YtGlassSlabShape,
  YtMiniAfter, YtMiniAfterLayout, YtMiniAfterOver, YtMiniAfterTextures, YtMiniAfterUnder,
  YtMiniBleed, YtMiniClay, YtMiniClayLayout, YtMiniClayOver, YtMiniClayTextures, YtMiniClayUnder,
  YtMiniCustom, YtMiniCustomUnder, YtMiniDesign, YtMiniDesigns, YtMiniDockBar, YtMiniEditorial,
  YtMiniEditorialLayout, YtMiniEditorialOver, YtMiniEditorialTextures, YtMiniEditorialUnder,
  YtMiniFrequency, YtMiniFrequencyTextures, YtMiniFrost, YtMiniFrostLayout, YtMiniFrostOver,
  YtMiniFrostTextures, YtMiniFrostUnder, YtMiniGeometry, YtMiniGlass, YtMiniHost, YtMiniKiesel,
  YtMiniKieselLayout, YtMiniKieselOver, YtMiniKieselTextures, YtMiniKieselUnder, YtMiniLook,
  YtMiniMerge, YtMiniModule, YtMiniMovo, YtMiniMovoLayout, YtMiniMovoOver, YtMiniMovoTextures,
  YtMiniMovoUnder, YtMiniParts, YtMiniPictureRules, YtMiniPop, YtMiniPopLayout, YtMiniPopOver,
  YtMiniPopTextures, YtMiniPopUnder, YtMiniRestore, YtMiniRestoreRules, YtMiniRiseRules,
  YtMiniShapes, YtMiniShapesMath, YtMiniShapesOver, YtMiniShapesTextures, YtMiniShapesUnder,
  YtMiniSide, YtMiniSideLayout, YtMiniSideParts, YtMiniSideTextures, YtMiniStandard,
  YtMiniSynthwave, YtMiniSynthwaveTextures, YtMiniTextures, YtMiniTouch, YtMiniYouTube,
  YtMiniYoutubeLayout, YtMiniYoutubeParts, YtMiniYoutubeTextures, YtMinimizeDrag,
  YtMinimizeGeometry, YtMinimizeModule, YtPageStart, YtSoftClose, YtSoftCloseRules, YtUnderFinger
- `Y/news/` (30): YtNews, YtNewsChannelRules, YtNewsChannels, YtNewsChatCompletions, YtNewsGemini,
  YtNewsGestureRules, YtNewsGestures, YtNewsHome, YtNewsHttp, YtNewsLayer, YtNewsMerge, YtNewsModel,
  YtNewsMotion, YtNewsOpenAi, YtNewsQuotes, YtNewsSeen, YtNewsStories, YtNewsStory,
  YtNewsStoryEdits, YtNewsStoryPage, YtNewsSummary, YtNewsSummaryApi, YtNewsSummaryKey,
  YtNewsSummaryKeyPreference, YtNewsSummaryModel, YtNewsSummaryProvider, YtNewsSummaryUi,
  YtNewsText, YtNewsTextures, YtNewsTranscript
- `Y/player/` (34): YtBatteryCapLabel, YtBatteryCueModule, YtBatteryCueView, YtChapterTap,
  YtChapterTapLabel, YtHoldDirection, YtHoldGesture, YtHoldLayout, YtHoldTileStyle, YtHoldTilesView,
  YtLoopChipView, YtLoopController, YtLoopPlan, YtLoopSheet, YtLoops, YtPageLayoutRules,
  YtPlayerGestureModule, YtPlayerGesturePrefs, YtPlayerHost, YtPlayerHudStyle, YtPlayerModules,
  YtPlayerTouch, YtReturnChipView, YtRewindChip, YtRewindMemory, YtScrubLensView, YtScrubLive,
  YtScrubPrecision, YtSharePlan, YtShareScrub, YtShareScrubSource, YtShareTokenView, YtSpring,
  YtStreamErrorModule
- `Y/scene/` (3): YtSceneCompose, YtSceneModule, YtSceneSheet
- `Y/search/` (6): YtSearchData, YtSearchEntry, YtSearchInks, YtSearchRules, YtSearchUi, YtSeenRow
- `Y/shorts/` (9): YtShortsLook, YtShortsMath, YtShortsPlayer, YtShortsPrefs, YtShortsScreen,
  YtShortsSource, YtShortsStyle, YtShortsTimeline, YtShortsView
- `Y/sound/` (3): YtSound, YtSoundEngine, YtSoundShaping
- `Y/ssi/` (47): YtSsi, YtSsiAiPlan, YtSsiArchiveCheck, YtSsiBenchRunner, YtSsiBenchmark,
  YtSsiBoundary, YtSsiCalibration, YtSsiCaptions, YtSsiChain, YtSsiCharsMap, YtSsiChronology,
  YtSsiClassicEntry, YtSsiClipModule, YtSsiDb, YtSsiEmbedder, YtSsiEviction, YtSsiEvidenceUi,
  YtSsiFusion, YtSsiHfChecksum, YtSsiIndexRules, YtSsiIndexer, YtSsiIntent, YtSsiJson3Gate,
  YtSsiLayer, YtSsiLearning, YtSsiModel, YtSsiModels, YtSsiPlayRules, YtSsiPrefs, YtSsiQuoteCheck,
  YtSsiRanker, YtSsiReport, YtSsiRerank, YtSsiResearch, YtSsiRoute, YtSsiScores, YtSsiSearch,
  YtSsiSegmenter, YtSsiSemanticSegmenter, YtSsiSettings, YtSsiSources, YtSsiStance, YtSsiStances,
  YtSsiText, YtSsiTokenizer, YtSsiVectors, YtSsiVoice
- `app/src/main/java/androidx/constraintlayout/motion/widget/` (1): YtMotionAccess

</details>
<!-- /gen:inventory -->
