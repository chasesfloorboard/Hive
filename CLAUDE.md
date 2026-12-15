# Hive - project briefing for Claude Code

## Module conventions for EVERY future change (binding — this is how the ship stays clean)

The goal: a bug lives in one small, named, tested file, never in a multi-thousand-line screen/ViewModel.

1. **New code goes in a focused module/file, never piled into an existing large one.** The mobile app is
   already split into Gradle modules by concern (`:core` `:streaming` `:playback` `:sync` `:soulseek`
   `:widget`); keep that discipline. A new feature gets its own file/class in the right module; a Compose
   screen or ViewModel that's growing past ~1k lines gets a slice pulled out, not more piled on. When you fix
   a bug in a big file, prefer to extract the slice you touch — leave it smaller, never larger.
2. **One concern per file.** Put shared logic in `:core` (pure, unit-testable), not copy-pasted into screens.
3. **Every change:** build + unit tests green (`cd mobile/android && JAVA_HOME=/usr/lib/jvm/java-21-openjdk
   bash gradlew --no-daemon testDebugUnitTest assembleDebug`), and **commit per change** — never let the
   working tree drift (the vc177→vc188 incident: ~11 shipped betas lived only as uncommitted changes).
4. **Tests assert behaviour, not source text.** Edit the stable per-subsystem test; don't append build-N files.

The desktop app follows the same spirit (its version is in `docs/ai/ARCHITECTURE.md` → "Conventions for EVERY
future change": `createX(deps)` factories for the main process, dual-mode `window.HiveX` modules for the
renderer, a test per module, an eslint gate). Both apps: small, named, tested, one concern per file.

## Working from the cloud (claude.ai/code), with the user's PC off

The user sometimes talks to Claude from their phone while their PC is off. A
cloud session works on this public repo only; it has no access to the PC, the
phone, or the user's music, and none of the user's personal details belong in
this repo (no names of their machines, paths under their home, IP addresses,
phone serials or song lists).

- **Hive Mobile changes reach the phone by themselves.** Bump `versionCode`
  (+1) and `versionName` in `mobile/android/app/build.gradle.kts`, commit to
  `main` (or merge a PR into it). `.github/workflows/hive-mobile.yml` tests,
  builds the signed APK and replaces `HiveMobile.apk`/`HiveMobile.json` in the
  `hive-mobile` release; the phone offers it as "Update available". Check the
  workflow run passed before telling the user it's on the way.
- **Desktop Hive changes** wait for the PC: they're pulled into the user's
  local copy and deployed the next time it's on. Say so.
- You can't run the app on a device here. Build and run the unit tests
  (`cd mobile/android && bash gradlew testDebugUnitTest assembleDebug`;
  `node --test test/*.test.js` for the desktop) and say what wasn't tried on a
  phone.
- Explain changes to the user in plain words; they read on a phone.

**Open handoff (2026-12-15):** read `docs/ai/HANDOFF-2026-12-15.md` first: fixes shipped from the cloud while the PC was off, and what's left to check on the PC and phone. Delete the file and this line once done.

**Hive 2.0 (2026-10-14):** MusicBee's features and settings were added (equaliser, crossfade, column browser, organise/convert/tag tools, MusicBee import, layout and theme customisation...). Read `docs/HIVE-2.0.md` before touching any of it; it lists where each feature lives and the headless test recipe.

Hive is a vibe-coded Electron/GStreamer music player at pre-release build 258.
This file exists so a fresh Claude Code session doesn't have to rediscover
what a previous chat-based session (claude.ai) already found. Read this
before making changes, especially to playback/volume code.

## Version note - read this first

This checkout was built from a "build258" zip. If a separately-maintained
local build (e.g. anything the user calls "Hive-rcc.1.148392.0" or similar)
is newer, it may contain changes not reflected here. If the user mentions
another local copy, ask before assuming this checkout is the source of
truth - diff or merge rather than overwrite.

## Your environment: GNOME on Wayland, AMD CPU/GPU

This is confirmed, not just likely, to be the environment Hive was
originally vibe-coded on. `app/main/main.js` (~line 630-643) already
unconditionally forces `ozone-platform=x11` /
`disable-features=UseOzonePlatform` for the whole app on
`process.platform === 'linux'`, with a comment stating outright: "On a
GNOME Wayland desktop this intentionally runs through XWayland... 0.9
used the legacy X11 path and its window-manager decorations matched the
user's desktop theme." So the main window already runs through XWayland,
not native Wayland - don't suggest adding that flag, it's redundant.
The same block also unconditionally disables GPU vsync
(`disable-gpu-vsync`), with a comment citing "repeated
GLSurfacePresentationHelper GetVSyncParametersIfAvailable() failures on
the target Linux desktop" - another Chromium/compositor workaround
already baked in for this exact setup.

Given all that, if the user hits blank windows, misplaced titlebar
controls, a broken drag region, or GPU-adjacent rendering glitches, it is
NOT a config-flag problem - those are already forced. Look instead at:
the window-control hit-testing code from builds 233/234 (search
`main.js`/`renderer.js`/`styles.css` for `window-titlebar-row` and
`app-region`), the rejected-WCO history in the changelog (don't
reintroduce Window Controls Overlay), and whether XWayland itself
(not Hive) is the actual source, which changing Hive's code can't fix.
The Spotify *helper* client is a separate case and has its own X11
forcing further down `main.js`/`install.sh` for the same underlying
reason - don't conflate the two when debugging.

## What Hive is

- Electron desktop app, Linux-first, local GStreamer playback (native C
  helper in `app/native/gstreamer-player.c`), plus Spotify/Spicetify and
  podcast providers.
- `app/main/main.js` (~7,200 lines) and `app/renderer/renderer.js`
  (~16,000 lines) are monolithic files doing almost everything for their
  process. This is the single biggest structural problem in the codebase.
- `docs/ai/HIVE-METADATA-BACKEND-CANON.md` is the project's own canonical
  architecture doc for the metadata subsystem, written as of build 258.
  Treat it as authoritative for that subsystem the same way this file is
  meant to be authoritative for the whole project going forward.
- `CHANGELOG.md` has ~258 build entries. Read it with suspicion: many
  builds are diagnostic dead ends, not intentional final states.

## The core problem: a whack-a-mole development pattern

The changelog shows volume/mute/transport-ramp code rewritten from scratch
at least 8 times across builds 168-257 (search the changelog for "volume"
to see it). Root cause found this session: **every fix-build wrote a new
`buildNNN-*.test.js` file locked to that exact build's literal source
text/regexes, and nothing ever retired the old ones.** A future AI session
(or human) would see a wall of "failing" tests, not realize most were
mutually contradictory relics of superseded diagnostic builds, and rewrite
working code to chase them - creating a new regression and a new stale
test file. Repeat.

**Do not repeat this pattern.** Concretely:
- Prefer a small number of stable test files per subsystem
  (e.g. `test/volume.test.js`, `test/transport.test.js`) that get *edited
  in place* when behavior legitimately changes, not appended to forever.
- Tests should assert *behavior*, not exact source text/whitespace/variable
  names, wherever possible. Regex-matching literal code shape is what let
  this thrash happen for 90+ builds.
- If a test is failing, check the changelog and canon docs FIRST to see if
  the code was legitimately changed on purpose before assuming the code is
  wrong and "fixing" it back.

## What was done in the prior (claude.ai) session

1. **Real bug found and fixed:** `resources/python/tag_helper.py` computed
   its own directory (`resources/python/`) and inserted *that* onto
   `sys.path` to find the bundled `mutagen` package - but mutagen actually
   lives in `resources/mutagen/`, a sibling directory. Every metadata
   write (rating, Love, tags, artwork) through the "canonical Mutagen
   backend" was silently failing to import mutagen. Fixed by inserting
   `HERE.parent` instead of `HERE`. Three test files
   (`test/native-metadata-batch-write.test.js`,
   `test/native-tag-editor-write.test.js`,
   `test/artwork-type-swap.test.js`) had independently copy-pasted the
   same wrong relative path and were fixed too. Verify this is still
   correct before doing anything else - it's foundational.

2. **Full test suite cleaned up: 549/549 passing.** Started at 529/572.
   Of the ~43 original failures, one class was the mutagen bug above; all
   but one of the rest were confirmed stale tests from superseded
   diagnostic builds (the volume/transport-ramp saga), not real bugs.
   Deleted entirely (every test in them was about now-removed code):
   `build193-volume-smoothing.test.js`,
   `build238-volume-user-authority.test.js`,
   `build250-smooth-user-volume.test.js`,
   `build255-mp4-rating-artwork.test.js` (tested `writeMp4RatingTag` in
   `main.js`, which build 258's metadata consolidation made dead code -
   see "known cleanup debt" below). ~19 other files were edited in place
   (stale/contradictory tests removed or rewritten to match current
   behavior, valid tests kept). Two sub-bugs found in the tests
   themselves while doing this: several files asserted
   `fs.readFileSync('BUILD').trim() === '247'` (or similar) - a one-off
   sanity check for a single build mistaken for a permanent regression
   test - removed. One file (build 246) asserted the literal *opposite*
   of current intended behavior (volume slider being visual-only, from a
   diagnostic build later intentionally reverted) - deleted rather than
   "fixed", since making it pass would re-encode the regression.

3. **Caveat:** the prior session ran entirely in a sandboxed container. It
   never compiled `app/native/gstreamer-player.c` or launched the actual
   Electron app with real audio hardware - everything was verified via
   static source analysis and the Node test suite only. You can actually
   build and run it. Do that early; it may surface real bugs the prior
   session structurally could not see.

## What's next, roughly in priority order

1. **Compile and run the real thing first.** This is the highest-value
   thing you can do that the prior session couldn't.
2. **Remove confirmed dead code.** `writeMp4RatingTag`,
   `makeMp4FreeformRatingAtom`, and their supporting MP4-atom helpers in
   `app/main/main.js` (~line 6600-6660) are no longer called anywhere -
   the actual rating-write path (`embedRatingInFile`) now goes through
   the Mutagen backend unconditionally for every format. Verify no other
   caller exists, then delete.
3. **Split `main.js` and `renderer.js` into modules.** This is the actual
   structural root cause behind most of the "UI bugs and inconsistencies"
   the user originally reported - unrelated concerns (UI, playback state,
   IPC) share scope in two giant files, so an unrelated change can
   silently break something else. Suggested seams for main.js: IPC
   handlers / library-scan+cache / worker lifecycle / GStreamer bridge /
   window+tray. For renderer.js: sidebar / now-playing+queue / settings /
   theme / tag-editor.
4. Only after that: go bug-hunting on the user's actual reported UI bugs.
   Before this session, it wasn't possible to tell which reported bugs
   were real product bugs vs. artifacts of the test debt above - the
   signal was too noisy to trust.

## 1.0 scope decisions (explicit, not accidental)

- **Localization/i18n is intentionally out of scope for 1.0.** The renderer
  (`app/renderer/renderer.js`/`index.html`) has all UI text as literal
  English strings throughout, with no translation layer. This matches how
  most comparable Linux-first players ship (English-first, locales added
  post-1.0) and retrofitting i18n into a ~16,000-line renderer with no stated
  goal of reaching non-English-speaking users at launch would be a large,
  low-value effort right now. Revisit if that goal is ever stated explicitly
  - at that point this decision should be replaced, not silently overridden.
- **Plugins run sandboxed (done 2026-10-29).** Each plugin runs in its own
  `<iframe sandbox="allow-scripts">` (`app/renderer/plugin-frame.html`, no
  origin, CSP with no network); `plugin-sandbox.js` is Hive's side (permission
  checks, events, laying the frame over the plugin's page) and `plugin-frame.js`
  the runtime inside (Hive sends its source to the frame's hash-allowed boot
  script, because an opaque frame can't load scripts from disk). Main process:
  `webRequest.onBeforeRequest` cancels any request from a frame, WebRTC UDP is
  off, and a frame that loads a second page is removed. The main window's CSP
  no longer has `'unsafe-eval'`, and `plugins:run` is gone. Plugin CSS should
  size by `var(--hive-vh)`/`--hive-vw` (Hive's window). Known, accepted: a
  plugin can fetch files inside the library via `mbfile:` (bypassCSP) but has
  no way to send them anywhere. Verified with a probe plugin and a pixel
  comparison of the Visualizer (identical). Tests: `test/plugin-sandbox.test.js`.
- **Electron 45.2.3 (upgraded from 33.2.0, 2026-11-06).** Keep it exact in
  `package.json` (`scripts/check.js` checks it). Checked for the upgrade: the
  same screens on 33 and 45 differ by under 0.05% of pixels (font smoothing);
  the playing-song Love stress test (63 runs), the phone e2e suites (31 + 10)
  with the PC on 45, all node tests, and the Windows build under Wine pass.
  The themed window bar must keep looking and behaving as on 33 on the user's
  GNOME desktop (X11/XWayland via `ozone-platform=x11`): drag, double-click to
  maximise, min/max/close, resize edges, snapping, and the system frame when
  the setting is off. Bump Electron the same way: side-by-side screenshots,
  the stress test and both e2e suites, then the user tries the bar.
- **GitHub Releases/`electron-updater`** are wired up (`app/main/update-checker.js`).
  **Done, 2026-09-21:** the real GitHub repo now exists
  (github.com/chasesfloorboard/Hive, public; old links from the account's
  earlier name redirect), `package.json`'s
  `build.publish.owner` is `chasesfloorboard`, and this
  session's pending work is committed and pushed to `main`. Auto-update can
  now actually resolve a release once one is published there.

## Status as of 2026-09-20 - read this to pick up where the last session left off

**Update, 2026-09-21: a git repo now exists and is pushed to
github.com/chasesfloorboard/Hive (public, `main` branch).** The note below about
"no git repo yet" is stale -- see the GitHub Releases/`electron-updater`
scope-decision entry above for what changed. Full test suite: 698/698
passing (`node --test test/*.test.js`) as of the same date.

*(Original 2026-09-20 note, kept for history: "No git repo exists yet in
this checkout... Full test suite: 605/605 passing.")*

Since the "What's next" list above was written, a long session worked
through a 1.0 pre-release punch list the user asked for (plugin support,
professional-open-source-player gaps, bulk album actions, etc). Completed
in that pass, still true today unless a later session's notes here say
otherwise:
- Fixed the mutagen-import bug (see "What was done" above) - still the
  foundational fix, unchanged.
- Fixed a duplicate-USLT bug in `resources/python/tag_helper.py`'s
  `set_uslt`/`set_comm` (malformed ID3 language codes like `'   '`/`'XXX'`
  weren't matching the "default language" check, so writes added a second
  USLT frame instead of replacing the old one). Migrated the user's library
  off embedded synced lyrics to plain (with backups) and deduplicated 6
  affected files as a result of finding this bug.
- Extracted `app/main/metadata-writer.js` (`createMetadataWriter(deps)`) and
  `app/main/update-checker.js` (`createUpdateChecker({autoUpdater})`) out of
  `main.js`, both dependency-injected so they're unit-testable with fakes
  instead of only via source-text regexes - this is the pattern to reuse
  when doing the main.js/renderer.js module split (items 3/#10/#11 below).
- Added: crash reporting (electron `crashReporter`, local-only), GitHub
  Releases auto-update via `electron-updater` (check-then-ask, never silent
  install), a plugin-install trust-disclosure dialog, CI
  (`.github/workflows/test.yml`, inert until a real GitHub repo exists).
- Removed both broken bundled visualizer plugins (Monstercat + the example
  spectrum plugin) and their dead tests entirely - to be rewritten from
  scratch later, not patched.
- Fixed a real bug: playing a track no longer triggers a full library
  rescan (the P_count/play-count write wasn't calling
  `markLibraryInternalWrite`, so Hive's own write looked like an external
  file change to the watcher).
- Rewrote `showAlbumContextMenu` in `app/renderer/renderer.js` for bulk
  multi-select: selecting several albums (Ctrl/Cmd+A or click-drag) and
  right-clicking now applies playlist-add/queue/rating/tag actions to all
  selected albums, not just the one under the cursor.
- Relaxed CSP to add `script-src 'unsafe-eval'` app-wide, needed for
  `plugins:run`'s `new Function(source)` - a deliberate, accepted tradeoff
  (see the CSP comment in `index.html` and the plugin-isolation scope note
  above) pending real plugin sandboxing, not an oversight.

### Open tracked items (in rough priority order)

- **#9 - Plugin isolation: DONE 2026-10-29** (see "Plugins run sandboxed"
  above; the `'unsafe-eval'` relaxation is gone).
- **#10 / #11 - Split `main.js` and `renderer.js` into modules.** Same as
  item 3 in "What's next" above; still not started. Use the
  `metadata-writer.js`/`update-checker.js` dependency-injection extraction
  pattern as the template.
- **#12 - Consolidate the `buildNNN-*.test.js` proliferation - PARTIALLY
  DONE, not exhaustive.** Of ~82 buildNNN files that originally existed, two
  clusters are now fully consolidated:
  - Love/Favorites (15 files) -> `test/love-metadata.test.js` (Love tag
    semantics, playback-safe writes, native-tag fallback reads, durable DB
    projection) and `test/playlist-sidebar-navigation.test.js` (Favorites as
    a sidebar/tab entity, playlist pinning, Playlist Info propagation). Five
    unrelated stray tests that were embedded in those 15 files got relocated
    to their real homes (`test/build150-gstreamer-recovery.test.js`,
    `test/build201-first-library-integrity-audit.test.js`,
    `test/build192-playlist-music-tabs.test.js` x2,
    `test/build195-lyrics-settings.test.js`,
    `test/build196-add-tab-circle.test.js`).
  - Volume (8 files: build151/214/215/239/241/246/253/257) -> merged into
    the already-good `test/volume.test.js` (MUTE_DEFERRED gate, linear
    slider-to-engine mapping, no-dispatch-timer coverage). build214/215 and
    build253/257 turned out to be fully redundant with existing
    `test/volume.test.js` coverage once compared line-by-line and were
    deleted outright rather than merged. Four unrelated stray tests
    misfiled under volume/transport build names were relocated:
    build239 (playback-time text color) and build246 (Light-theme back
    arrow) -> `test/build236-light-theme-readability.test.js`; build241's
    window-titlebar-row CSS -> `test/build162-window-chrome.test.js`;
    build151's generic GStreamer-diagnostics-event test ->
    `test/build216-in-app-diagnostics.test.js`.
  **Do not mark #12 fully complete until the remaining ~59 buildNNN files
  get the same treatment** - gstreamer/lyrics/tabs clusters likely still
  have strays beyond the ones already found. When resuming this, read a
  cluster fully before touching it (as both passes so far did) - don't
  delete a buildNNN file without confirming every test in it either has a
  home elsewhere or is genuinely obsolete (verify against current source,
  don't assume the old assertion is still true).
- **#16 - Accessibility audit - fixes #1-#4 DONE, #5/#6 still open.**
  Findings, fix status, and the reasoning behind each fix:
  1. **FIXED.** The global tooltip system (`renderer.js`'s
     `prepareTooltipNode`) strips every `title` attribute into a non-ARIA
     `data-tooltip` and deletes `title`, which silently removed the only
     accessible name from icon-only buttons that relied on `title` alone.
     Rather than hand-adding `aria-label` to just the originally-enumerated
     buttons, `prepareTooltipNode` itself now mirrors `title` into
     `aria-label` (when one isn't already set) before removing `title` -
     this covers every current AND future title-only icon control, not a
     fixed list.
  2. **FIXED.** All 14 `.modal-close` buttons in `index.html` now have
     `aria-label="Close"` (5 already did; 11 were missing it).
  3. **FIXED.** `openModal()`/`closeModal()` (`renderer.js`, next to
     `modalTabTrap`) now: set `role="dialog" aria-modal="true"` (and
     `tabindex="-1"` as a fallback) on the modal's inner `.modal` panel;
     move focus to the panel's first focusable element on open; trap Tab
     inside the panel while open (`modalTabTrap`); and restore focus to
     whatever was focused before the modal opened, on close.
  4. **FIXED.** `.pb-meta` (wraps `#pb-title`/`#pb-artist`) is
     `aria-live="polite"`; `#notice-body` (`showAppNotice`'s modal content)
     is `aria-live="assertive"`. `#about-update-status`'s existing
     `aria-live="polite"` was the reference pattern for both.
  5. **FIXED 2026-10-29** (`app/renderer/keyboard-access.js`): Tab reaches
     album cards and the song/queue lists, arrows move, Enter = double-click,
     Space = click, Menu/Shift+F10 opens the context menu, which has menu
     roles and arrow keys. Originally: `.album-card`, `.song-row`, `.queue-row`, and
     interactive `.rating-star` are plain unlabeled `<div>`/`<span>`
     elements with only mouse click handlers - no `role`, `tabindex`,
     keydown-for-Enter/Space, or (for stars) per-star `aria-label`. The
     custom context menu's individual items are already real `<button>`s
     with good semantics (use as reference), but the menu container itself
     lacks `role="menu"` and arrow-key navigation.
  6. **FIXED 2026-10-29** (focus-visible rules at the end of styles.css).
     Originally: `:focus-visible` styling
     (`styles.css` ~3162-3165) only covers real
     `<button>`/`<input>`/`<select>`/`<textarea>` plus a few specific
     component classes - once #5's elements get `tabindex`, they'll need
     matching `:focus-visible` rules added too.
  Real functional/DOM-text tests for #1-#4 live in the new stable
  `test/accessibility.test.js` (not a buildNNN file) - edit it in place
  when #5/#6 get fixed, don't create a second file.
- **#20 - Upgrade Electron: DONE 2026-11-06** (45.2.3; see the Electron note
  above). Lower priority, still open: `dbus-next@0.10.2` pulls an old
  `node-gyp`/`request`/`tar` chain (install-time only).

## Security audit, 2026-09-21/22 - one real finding, fixed

A pre-1.0 security audit (built-in `runSecurityAudit` in
`beta-diagnostics.js` plus a deeper manual pass) found one real,
"must fix before 1.0" issue: **fixed.** `tracks:deleteFromDisk` and the
`mbfile://` protocol handler already rejected any path outside every
configured library folder (`isPathInsideFolder()` against
`config.folders`), but the metadata/artwork write handlers
(`track:writeArtwork`/`modifyArtwork`/`removeArtwork`/`removeFrontArtwork`/
`writeTags`, plus the `metadata:saveBatch` queue used by Tag Editor Save
and Auto-Tag) only checked that the file existed. A track record pointing
outside `config.folders` (e.g. via an imported playlist referencing an
external file) could have that file silently rewritten by an ordinary
Love/Rating/tag edit. Fixed with a shared `isTrackPathAllowedInLibrary()`
guard (same `isPathInsideFolder()` check) at every entry point - the 5
single-file IPC handlers and the batch queue's per-job loop. Covered by a
new test in `test/build256-metadata-safety.test.js`.

Two low-severity, non-blocking items noted but not fixed (their own risk is
low - `file:showInBrowser`/`files:startDrag` only reveal/drag a path, no
content read/write): could get the same guard in a future pass if desired,
not required for 1.0.

Everything else checked out clean: native C buffer handling (GLib-safe
allocators, bounds-checked `snprintf`), `tag_helper.py` (no
`subprocess`/`eval`/`exec`/`pickle` on untrusted input), no hardcoded
secrets, renderer `innerHTML` sites consistently go through
`escapeHtml()`/`esc()`, network calls hit fixed hardcoded hosts (no SSRF
vector in this single-user offline-first threat model), and the plugin
sandbox boundary (`window.HivePlugin` in `renderer.js`) is correctly
narrow - no fs/child_process access despite `new Function()` execution,
consistent with the CSP `'unsafe-eval'` tradeoff already documented above
as deliberate and accepted.

### Already completed this punch-list pass (don't redo)

Crash reporting, auto-update wiring, CI workflow, i18n scope decision,
plugin-trust disclosure, bulk album multi-select context menu, and the
mutagen/USLT-duplicate/library-rescan bug fixes above are all done. If a
future session's notes contradict this list, trust the more recent note.

## 1.0 shipped, 2026-09-22

`v1.0.0` is tagged, released on GitHub (github.com/chasesfloorboard/Hive), with a
verified downloadable source archive (portable-mode/external-drive install
confirmed end-to-end, security fix included, README rewritten as the
project's public landing page). Full test suite: 701/701. The remaining
volume popping (see "Volume architecture" below) shipped as a known,
explicitly-accepted-for-1.0 issue, not silently unresolved - don't
"rediscover" it as a surprise regression.

## 1.0.3 released, 2026-09-27 -- Linux and Windows

Linux: `Hive-1.0.3-Linux.tar.gz` (a `git archive` of the tag).
Windows: `Hive-1.0.3-Win-x64.zip`, built on Linux by `scripts/build-windows.sh`
(Zig cross-compiles the helper against MSYS2's GStreamer; the runtime,
including gst-libav, ffmpeg.exe and metaflac.exe, is resolved from real DLL
imports; python.org embeddable Python; electron-builder `--win dir` with
`asar: false`). Build from that script, not from the 1.0.2 Windows zip -- that
was a concept build from another tree.

Windows gotchas already fixed, don't reintroduce: app.asar broke every forked
worker (relative requires into the archive); Windows won't replace an open
file (see `app/main/replace-file.js` and the gapless `setPlaybackProtectedPath`
in the STREAM_START handler); Windows Python pipes default to cp1252 (the
Python scripts reconfigure stdin/stdout to UTF-8); Discord uses named pipes
there. Linux-only on purpose: bit-perfect/output selection, MPRIS (Windows gets
tray + globalShortcut media keys), MTP sync, Spotify.

Audit harness used (keep the approach): run the zip under Wine on Xvfb with
`--remote-debugging-port`, drive it over CDP (scan, Love/rating/tags/artwork,
playback of every format, gapless, watcher, restart persistence, quit) and
check the files independently from Linux with tag_helper/mutagen. Wine inflates
timings (first play ~2 s, then ~0.7 s); judge latency on real Windows.
`test/windows-port.test.js` covers the Windows code paths.

## Updates and releases (1.0.4+)

Settings → About → Check for updates uses `app/main/portable-updater.js` on
every build Hive ships (electron-updater is only wired for installer builds
with `app-update.yml`, which Hive doesn't produce). It reads GitHub's latest
release for `package.json` `build.publish`, so **a release must carry assets
named `Hive-<version>-Win-x64.zip` and `Hive-<version>-Linux.tar.gz`**, and
the tag must be `v<version>` matching `package.json`. The Windows zip's top
folder is `Hive/`; the Linux tarball is `git archive --prefix=hive-<version>/`.
The updater verifies the unpacked package's version before installing.

Installing swaps only the package's top-level entries and never touches
`PROTECTED_NAMES` (user data). Test hooks: `HIVE_UPDATE_FEED_URL` points the
check at a local release JSON; `HIVE_TEST_PWSH=<pwsh>` runs the PowerShell
installer test on Linux (portable pwsh from github.com/PowerShell/PowerShell
works). Release steps: bump `package.json`/`package-lock.json`, changelog,
commit, tag, `scripts/build-windows.sh`, `git archive` the tag, then
`gh release create` with both assets.

## Post-1.0: Visualizer plugin (the user's actual answer to "make a
plugin")

The plugin the user originally planned to write for 1.0 turned out to be a
visualizer - deliberately deferred to its own post-1.0 pass rather than
rushed in. Source to build it from:
https://github.com/marcopixel/monstercat-visualizer (an existing
open-source visualizer the user wants adapted, not built from scratch).

Plan, as the user described it:
1. Pull in that project's source, strip it down to just the actual
   visualizer rendering logic - not a wholesale import of its UI/packaging.
2. Wire it up as a Hive plugin (see `docs/PLUGIN_API.md` and
   `docs/EXTENSIONS.md` for the existing plugin contract - plugins run via
   `new Function(source)` in the renderer with a narrow `window.HivePlugin`
   API, per the security audit above; the sandboxing caveat already
   documented under "1.0 scope decisions" applies here same as any other
   plugin).
3. The plugin should create a NEW tab on the LEFT sidebar (alongside the
   existing pinned nav items - see `sidebarNavigation`/tab machinery in
   `renderer.js`), labeled **"Visualizer"**.
4. That tab's content: the current track's artist picture, the visualizer
   itself, and the track name - i.e. a dedicated now-playing-with-visuals
   view, not just the raw visualizer output alone.

Note: two earlier bundled visualizer plugins (Monstercat + an example
spectrum plugin) were removed entirely earlier in this project's history
for being broken, with a note to rewrite from scratch rather than patch
them (see "What's next"/completed-punch-list history above) - this
Monstercat-visualizer pull is that promised rewrite, using a real
upstream project as the base this time instead of starting from nothing.

**Done, 2026-10-08.** The plugin is `resources/hive-plugins/monstercat-visualizer`
(seeded into the user's plugin folder by `seedBundledPlugins` in `main.js`;
bump its manifest `version` to push an update). It shows the playing track's
cover art (the user asked for cover art instead of an artist photo) in Hive's
theme. Plugin views use `Hive.ui.registerView` (see `docs/PLUGIN_API.md`
and `showPluginView` in `renderer.js`). The native helper's SPECTRUM events are
64 log-spaced bands (20 Hz-16 kHz) with a leading track-position timestamp;
the renderer holds each frame until playback reaches it (the analyzer runs
~1.1 s ahead of the speakers). Its auto-gain is capped so silence stays flat
(`MIN_REF_DB`/`SILENCE_DB` in plugin.js) - don't remove the cap.

## Subsystems added 2026-10-08 (read before touching scans or the library cache)

- `app/main/library-cache-store.js`: the only path to `library.json`. Reads
  share one in-memory object; writes are coalesced and flushed before
  `library:getCached` reads the files and before quit. Don't add direct
  `readJsonSafe/writeJsonSafe(LIBRARY_CACHE_PATH())` calls.
- Startup scan is skipped when nothing changed: `library-folder-snapshot.json`
  (folder mtimes from the last full scan) + `app/main/library-change-check.js`.
  Any Hive write to a library file must end up calling
  `queueOwnWriteSnapshotRefresh` (via `markLibraryInternalWrite`, or directly
  as the bulk Love path does), or the next launch rescans for nothing.
- Scheduled theme: `app/renderer/theme-schedule.js` (pure time logic, tested
  by `test/theme-schedule.test.js`).

**Data-safety rule (real incident, 2026-10-08):** never `rm -rf` a scratch
folder used as XDG_RUNTIME_DIR for a test app. A private `dbus-run-session`
starts `xdg-document-portal`, which mounts the user's real files inside it;
a cleanup deleted the user's ~/Downloads through that mount. For isolated test
instances, point `DBUS_SESSION_BUS_ADDRESS` at nothing instead, check
`findmnt` before deleting, and use `rm -r --one-file-system`.

## Volume architecture as of 2026-09-21 - the whack-a-mole saga continues, read before touching this again

This is the single most-rewritten subsystem in the project (see "The core
problem" above - 8+ rewrites across builds 168-257 before this session even
started). This session added at least 5 more real iterations, all validated
against real hardware/ears, not sandboxed guesses - **including one that
looked correct, shipped, and was then proven wrong by live testing and
reverted the same day.** Read the whole list before touching this again.

**Status at 1.0 ship, 2026-09-22: intentionally left half-fixed, not fully
resolved.** The ramp-finish double-apply bug and the ramp-start
cross-thread race (both documented in full below) were real bugs, genuinely
fixed, and made things noticeably better - confirmed by the user's own
listening test. **But there is still real, audible popping left after both
fixes**, and the user has explicitly decided NOT to chase it further before
1.0 ships - this is a deliberate scope call, not a belief that it's fully
solved. Do not read the "resolved and confirmed" framing on old fixes below
as "popping is gone" - it means those two specific bugs are gone; something
else in this same subsystem still causes audible popping.

**Do not reopen this investigation as unprompted pre-1.0 work.** If asked
to look at it again post-1.0, don't re-attempt any of the reverted
approaches below - start from "the two known bugs are fixed, something
else remains" and treat it as a genuinely new investigation (confirm the
exact trigger/character first, the way this session did) rather than
assuming it's a variant of either already-fixed bug
recurring.

**Current mechanism (sole mechanism again, after the revert below):
sample-accurate in-pipeline ramp.** `hive-user-volume` (a real GStreamer
`volume` element, positioned in its own bin immediately upstream of the
sink - NOT upstream of playbin's own ~1s internal queue, which is a real,
separately confirmed lag bug if this placement ever regresses) is driven by
a `GstPadProbe` on its own sink pad (`volume_ramp_probe_cb`). While a ramp
is active, the element's own "volume" property is forced to `1.0`
(pass-through) and the probe instead scales each buffer's raw PCM samples
directly and per-sample (`apply_sample_ramp`, via `gstreamer-audio-1.0`'s
`GstAudioInfo` - a real added build dependency, see `gstreamer-bridge.js`'s
pkg-config list). This replaced an earlier version that only set the
property once per buffer (a "staircase" with as few as one step per ramp if
the decoder handed off a large frame - a single FLAC block can be ~90ms -
indistinguishable from an instant jump). Bounded to the exact sample
formats GStreamer's own `volume` element supports (S16/S32/F32/F64
interleaved); anything else falls back safely to the old per-buffer
property step rather than risking scaling the wrong bytes.
`begin_user_volume_ramp()` always unconditionally resets its ramp anchor on
every single retarget (see item 2 below for why that's deliberate, not an
oversight).

**Tried and reverted, in chronological order this session - do not
reintroduce any of these without validating on real hardware first:**

1. **Rate-limiting how often the ramp re-anchors its start time during
   rapid retargeting** (skipping the anchor reset for retargets closer
   together than ~12ms, to reduce slope-jitter during a fast slider drag).
   Confirmed live that this made popping *worse*: during a sustained fast
   drag, the anchor never got refreshed at all (commands arrived faster
   than the rate limit, continuously), so it just aged while the target
   kept moving, and once enough time passed since that stale anchor every
   buffer started snapping instantly to whatever the target happened to be
   - a real, repeated instant jump.
2. **Routing volume through the real sink's own native "volume"/"mute"
   properties directly** (pulsesink exposes these as plain GObject
   properties - confirmed via `gst-inspect-1.0 pulsesink`, not assumed; no
   `GstStreamVolume` interface casting or `#include
   <gst/audio/streamvolume.h>` needed). The theory, directly adopted from
   how real GStreamer media players like Rhythmbox handle this: skip
   in-process ramping entirely and let PulseAudio/PipeWire's own
   audio-server mixing stage smooth the change, the same mechanism the OS's
   own system volume slider relies on for fast dragging. This shipped, was
   verified live (real playback, confirmed via `pactl`/PipeWire that the
   sink-input was genuinely active and receiving volume changes, not
   silently falling back to `autoaudiosink`), and the user confirmed they
   were running it - and it still popped. Worse: because
   `begin_user_volume_ramp()` skipped ramping entirely for this path
   (assuming the server would smooth it), a single big jump (e.g. 100% down
   to 14%, not even a fast drag) became a real, completely unramped instant
   change. **The core assumption - that PipeWire's pulse-compatibility
   layer auto-smooths a direct stream-volume property write - is now
   confirmed FALSE for at least this user's PipeWire setup.** Do not
   re-attempt this without first confirming, on real hardware, that the
   target system's audio server actually does this.
3. **GstStreamVolume element-discovery via playbin's
   `"deep-element-added"` signals** (builds 222/227, from before this
   session) - still correctly rejected, but for a narrower reason than an
   old comment here implied. That mechanism was fragile because it
   *discovered* the sink dynamically by walking playbin's internal graph.
   Item 2 above is a different, more direct mechanism (this app creates
   `sink` itself in `main()` and already holds a reference to it - no
   walking/discovery involved) and was rejected for a completely different,
   concrete reason (see above), not the old fragility concern.

**Update, same day: the real bug behind (a) was found and fixed - a
GstPadProbe timing bug, not a gain-curve-shape problem.** A `GstPadProbe` on
a SINK pad runs BEFORE the element's own `chain()` function processes that
same buffer. `volume_ramp_probe_cb()` used to restore `hive-user-volume`'s
"volume" property to the ramp's target in the SAME probe call where that
buffer's samples had just been manually scaled to that same target via
`apply_sample_ramp()` - so the element's own chain function then applied
gain a SECOND time to already-correctly-scaled samples, squaring the
effective gain. For low targets this is severe (target 0.14 → effective
~0.0196, an audible near-silence blip right as the ramp finishes) - and it
happens on every single ramp completion, so a fast drag (which completes
many short ramps in quick succession) hits it repeatedly. This exactly
matches the user's reported symptoms: worse on big jumps toward low
targets, and worse/more frequent during fast dragging. **Fix:**
`volume_ramp_pending_restore` defers the property restore to the START of
the *next* probe invocation - guaranteed to be a different, not-yet-processed
buffer - instead of the same buffer whose samples were just scaled. Also
cleared in `cancel_user_volume_ramp()` and `begin_user_volume_ramp()` so a
restore left pending from a ramp that just finished can't fire later and
clobber a new ramp's forced-1.0 pass-through state. Verified via live
compile/link + real playback (LOAD/PLAY/VOLUME over the native helper's
protocol, trace log confirms correct `finishing` timing for each
transition, no crashes), and since confirmed by the user's own listening
test (see the note at the top of this section) - popping from this cause
is resolved. Covered by
`test/volume.test.js`'s `'a finishing ramp defers its property restore...'`
and `'cancelling or retargeting a ramp clears any pending deferred
restore...'` tests. Explicitly ruled out as causes during this
investigation (measured live, not assumed): `gst_buffer_make_writable()`
copy overhead (always already-writable, 0-2us) and buffer granularity
(measured ~26ms/buffer on the user's real system, not the ~90ms worst case
originally feared).

**Separate, unrelated bug also found and fixed the same day: the real
output sink defaulted to whatever volume PipeWire's session manager
assigned a brand-new stream (the user observed 50%, not 100%), because
`main()` never wrote an explicit "volume"/"mute" property on `sink` at
startup.** This is not the popping bug and not a revival of item 2 above
(that was about routing the user's *continuous* slider changes through the
sink's property; this is a one-time unity pin at startup so the OS
mixer/sound-settings entry for this app always reads 100% while
`hive-user-volume` remains the sole real gain control). Fixed: `main()` now
explicitly creates `pulsesink` (falling back to `autoaudiosink` only if
that fails) and sets `volume=1.0, mute=FALSE` on it once, tracked via a
plain `sink_is_pulse` boolean - deliberately NOT via
`g_object_class_find_property()` introspection, since that exact call
shape is what `test/volume.test.js` guards against reappearing (it was the
signature of the reverted item-2 routing experiment). Covered by
`test/volume.test.js`'s `'the real output sink is pinned to unity
volume/unmuted once at startup...'` test.

The item-2 (native-sink-property routing) and item-1 (rate-limited
retargeting) reverts above are still correctly rejected and unchanged by
either fix in this update - both are about *continuous* volume control
during playback, not the one-time ramp-completion and startup-pin bugs
fixed here.

**Update, same day, after user re-test: startup-pin fix (#2 above) confirmed
working; ramp fix (#1 above) confirmed "the best it's been" but still very
slightly popping.** Found and fixed a second, smaller bug in the same
family as the finish-side double-apply bug - this one at ramp START rather
than finish, and a genuine cross-thread race rather than a same-thread
ordering mistake:

`begin_user_volume_ramp()` runs on the MAIN thread (`command_tick` is
invoked via `g_main_context_invoke(NULL, ...)` on the default
`GMainContext`, which is the thread running `g_main_loop_run(loop)` in
`main()`). `volume_ramp_probe_cb()` runs on GStreamer's own STREAMING
thread. `begin_user_volume_ramp()` used to force the "volume" property to
`1.0` directly, from the main thread, with no ordering guarantee relative
to the streaming thread. A buffer's probe call could read
`volume_ramp_active` as still stale-`FALSE` (so the buffer passed through
untouched, no direct sample scaling applied) while that SAME buffer's
`chain()` call, racing concurrently on the other thread, could read the
property AFTER it had already been forced to `1.0` - a real, brief jump to
unscaled full volume for one buffer (~26ms), heard as a small pop right as
a ramp starts. Small and easy to miss underneath the much larger
finish-side bug, which is presumably why it only became noticeable once
that one was fixed.

**Fix, same pattern as the finish-side bug:** a new
`volume_ramp_pending_start` flag, set by `begin_user_volume_ramp()` instead
of writing the property directly. The actual `g_object_set(..., "volume",
1.0, ...)` now happens from INSIDE `volume_ramp_probe_cb()`, on the
streaming thread, gated to only fire once `volume_ramp_active` has already
been observed `TRUE` for that buffer (i.e. after the existing `if
(!volume_ramp_active) return GST_PAD_PROBE_OK;` check, not before it) -
this guarantees the property write and that buffer's decision to apply
direct sample scaling always land on the same buffer, on the same thread,
eliminating the race rather than narrowing its window. Also cleared in
`cancel_user_volume_ramp()` and in the `ensure_ramp_audio_info()`-failure
fallback branch (which never enters pass-through mode, so a stale pending
flag there must not fire later out of context). Verified via live
compile/link + real playback (LOAD/PLAY, six rapid VOLUME retargets
including 1.0→0.14 and back, no crashes, only the pre-existing unrelated
`g_object_unref` warning), and since confirmed by the user's own listening
test (see the note at the top of this section) - popping from this cause
is resolved too. Covered by `test/volume.test.js`'s updated `'an active ramp
forces the element to a 1.0 pass-through...'` test and the new
`'cancelling a ramp also clears any pending start-force...'` test.

If the user reports *any* further popping after this, the finish-bug and
start-bug fixes above cover the two places this file's own code controls
the property/sample-scaling relationship - the next thing to suspect is
something outside this file's control entirely (e.g. PipeWire's own
resampler/graph quantum boundaries), not a third variant of the same
same-buffer-ordering bug.

## Volume popping: RESOLVED and confirmed by the user, 2026-09-26

The "something else remains" popping above was two more real bugs, both
found by recording the helper's actual output (steady tone into a PipeWire
null sink, then reading the envelope), not by listening or reading code:

1. **GstVolume at exactly 0.0.** It switches to GAP-flagged silence, and while
   in that mode about 1.4 s of audio piled up downstream. Raising the slider
   from 0 left the output frozen at the first step for about 1.4 s, then it
   jumped to the target: the pop, and the slider "fighting" the user.
   Dragging to 0.001 instead rose smoothly. Fix: `set_user_volume()` never
   writes below `USER_VOLUME_ELEMENT_FLOOR` (1e-6, -120 dB, still digital
   silence at 16/24-bit).
2. **The ramp was timed by wall clock** (`g_get_monotonic_time()` when the
   probe ran), but buffers arrive in bursts ahead of playback, so consecutive
   buffers got overlapping or skipped slices of the ramp. It is now timed in
   processed audio frames (`volume_ramp_elapsed_frames`), with the ramp state
   under `volume_ramp_lock`.

The user confirmed by ear that popping is fixed. Don't reopen this without a
new, specific report. Test-harness caveat: every null sink you create makes
apps like Discord pop up an "audio device added" prompt, so use ALSA's
`null` device (`HIVE_AUDIO_OUTPUT_DEVICE=alsa:null`) for no-sound path
checks, and ask before creating sinks.

**Bit-perfect output** (same date): selecting an `alsa:hw:...` output in
Settings → General → Audio output makes the helper use `alsasink` directly,
with no user-volume element and ReplayGain forced to 1.0. The renderer pins
the slider at 100% (`bit-perfect-output` body class), and the speaker icon
mutes via playbin. The device must be free: PipeWire releases it when idle,
and other apps can't use it while Hive holds it.

## Ground rules

- Read `docs/ai/HIVE-ENDGAME-DEVELOPMENT-PROMPT.md` and
  `docs/ai/HIVE-METADATA-BACKEND-CANON.md` before touching playback or
  metadata code, and keep them updated if the canonical approach changes.
- Don't create a new `buildNNN-*.test.js` file per session. Edit the
  relevant stable test file instead.
- When a test fails, check `CHANGELOG.md` and `docs/ai/` for whether the
  code was *intentionally* changed before assuming it's broken.
