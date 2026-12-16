# AGENTS.md — TurboSwap standing rules

These are standing instructions from the project owner. They are not suggestions and they do
not expire. Read this file completely before touching the repository, and re-read
`project-notes/` for the decision behind any area you are about to change.

App identity: **`com.neroturbo.swap`**, minSdk 30, targetSdk 37, arm64-v8a.
Current state: **1.1.0.27 (build 107) is the only good build.** On 2026-11-22 the owner rejected everything after it — 1.1.0.28, .29, .29d, .30a–.30g — and those APKs and links were deleted on request. See `VERSION_LOCK.md`. The phone holds a versionCode above 107, so any future build must number higher than that or it needs an uninstall, which deletes the models.

## Current state at the time of writing (keep this section up to date)

- **Locked good version: 1.1.0.27 / build 107.** APK at `releases/TurboSwap-build107-1.1.0.27-arm64.apk`.
- **No source snapshot of .27 exists** and none can be reconstructed - the APK holds AOT-compiled
  Dart. Recovering .27 behaviour means either re-shipping that APK or cutting the listed
  regressions out of the current tree (`VERSION_LOCK.md` has the list).
- **No live download links.** Every tempfile.org link was deleted on 2026-11-22 at the owner's request.
- **Build with `scripts/flash_build.sh`.** It restores tooling, kills the stale AOT compiler that
  caused both memory-death builds, and verifies the artifact. No retry loops.

## 0a. What to report after every build

**The owner's standing instruction: after any APK build, any build-changing edit, or a plain
compile, give the changelog entry and nothing else.** Not a summary of the work, not a tour of the
files. The `CHANGELOG.md` entry for the version being built, verbatim, is the deliverable.

- The link and the sha256 belong with it, because an entry without a receipt is a claim.
- Anything that would change what the entry says (a test that failed, a fix that did not land)
  is already in or missing from the entry - fix the entry, then hand it over.
- Anything that does NOT belong in the changelog (build hygiene, sandbox resets, retry counts,
  an OOM on the first attempt) stays out of the reply unless it changed the artifact.

## 0. Where to look first

- **Before any build:** `bash scripts/preflight.sh`. It checks the toolchain, verifies the
  signing-key fingerprint against the shipped APK, confirms `BUILD` is a bare integer, refuses
  to run when two JVMs are alive or RAM is tight, checks ABI filtering, and runs `analyze`.
  `bash scripts/preflight.sh --build` then does AOT and packaging **serially**, which is the
  only sequence that has ever been fast here.
- **Signing key backup:** `SIGNING_KEY_BACKUP/README.md`. The key exists in one place and cannot
  be regenerated. Read it once.
- **Proven build timings on 2 GB:** AOT alone ~1 min; package alone ~47 s at `-Xmx1100m`.
  The project default of 700m leaves packaging in a GC loop (measured 3h17m at 341m). These
  numbers are the reason the two steps are never combined.

## 1. Releases are gated by the owner

- No `assembleRelease`, no `flutter build apk`, no packaging, no signing, no uploading to a
  public host — until the owner types the words **"Go ahead"**.
- "Go ahead" means the phrase, typed by the owner. Not "sounds good", not "do it", not a
  thumbs-up, not your own judgement that the work looks finished.
- It applies to **one** build. It does not carry forward silently.
- If you think a build is ready, say so and stop.

**Note for an autonomous pipeline.** This gate exists because the owner was handed unrequested
APKs and lost confidence. It is a human-in-the-loop rule, and it does not translate to
hands-off automation: a robot has no one to say "Go ahead". If Antigravity (or any agent) is
given the release job deliberately, the equivalent control is **not** the phrase — it is that
releases happen only from a workflow the owner triggers by hand, and that section 2, section 3
and section 4 below are enforced by a check that fails the build. Until the owner says
otherwise, the phrase applies to every agent working in this repo.

## 2. Version discipline

`version.properties` at the repo root is the single source of truth. Gradle reads it:

```
MAJOR=1  MINOR=1  PATCH=0  HOTFIX=27  BUILD=100
        -> versionName 1.1.0.27   versionCode 100
```

- **`BUILD` is the `versionCode` and must stay a bare integer.** `build.gradle.kts` calls
  `.toInt()`. `BUILD=100b` fails the build with `For input string: "100b"`. The label suffix
  goes in `HOTFIX`, never in `BUILD`.
- **Never renumber.** Build 100 is build 100. Do not "clean up" 100 into 101, do not reset it
  to 1.x, do not derive a versionCode from the version name.
- **Rebuilding the same build number keeps the same `versionCode`.** 1.1.0.19 and 1.1.0.20 are
  both `versionCode 100` on purpose, so they install over each other. Advance `HOTFIX` for a
  rebuild; advance `BUILD` only when the owner calls for a new build.
- **`versionCode` must never decrease**, and a given `versionCode` must never be reused for a
  different `BUILD`. That is the rule that keeps a single line of installable APKs.
- Never change `applicationId` or `namespace`. Either one turns the next APK into a different
  app: it installs beside the old one instead of over it, and every setting is stranded.

## 3. Signing — the rule that broke the previous project

Release APKs are signed by **`android/turboswap-debug.keystore`**, wired up in
`android/app/build.gradle.kts` as `signingConfigs.create("pinnedDebug")`:

```
storeFile     android/turboswap-debug.keystore
storePassword android
keyAlias      androiddebugkey
keyPassword   android
```

**This key is pinned. Treat it as immutable.**

- **Never regenerate, replace, delete or "secure" this keystore.** It lives at
  `android/turboswap-debug.keystore` in the working tree and is **gitignored on purpose**
  (`.gitignore`: `*.keystore`), so it is not in the repository the owner pushes. That means the
  owner must keep their own backup of it, and a fresh clone cannot build a release until the
  file is put back in place. Do not commit it to "fix" this: a committed signing key lets
  anyone sign an update Android will accept as this app.
- **Never introduce `android/key.properties`** or a separate release keystore unless the owner
  asks for that specific change.
- **Never sign a release with `~/.android/debug.keystore`.** That file is generated per machine.
  A different machine means a different key, which means Android rejects the update with
  "App not installed", the owner uninstalls to force it, and the settings are gone.
- **Never "fix" a signing failure by regenerating the key.** If signing fails, stop and report.
  Regenerating is the one recovery that cannot be undone.
- The owner keeps the only backup of this keystore. Ask them for it before doing anything that
  would need it.

This is exactly the failure that ended `apexswapper`: an agent-generated build produced a
different key, the two APK lines stopped being able to update each other, and the project was
deleted. Do not repeat it.

**Known tradeoff.** The key is a debug key with a published password, so it is not a secret and
does not protect the app. It exists to keep one update line installable. Moving to a private
release key is an owner decision with a migration cost, not a cleanup task.

## 4. Building

Never run `assembleRelease` as one command — it re-runs the Flutter compile and has repeatedly
stalled past the tool timeout. Keep the compile and the packaging separate:

```bash
# 0. toolchain (wiped between sessions; ~80-95s)
source scripts/v2_build_environment.sh
bash scripts/v2_restore_build_tools.sh

# 1. Flutter release compile, alone
cd android
./gradlew :app:compileFlutterBuildRelease --no-daemon \
  --project-cache-dir /var/tmp/turboswap-android-project-gradle-cache

# 2. Gradle packaging only, reusing step 1's output
./gradlew :app:assembleRelease -x :app:compileFlutterBuildRelease --no-daemon \
  --project-cache-dir /var/tmp/turboswap-android-project-gradle-cache

# 3. verify before claiming anything
cd ..
BT=/var/tmp/turboswap-tools/android-sdk/build-tools/37.0.0
"$BT/aapt2" dump badging build/app/outputs/flutter-apk/app-release.apk | grep -E '^package:'   # versionCode 100
"$BT/apksigner" verify --print-certs build/app/outputs/flutter-apk/app-release.apk | grep -i sha-256
sha256sum build/app/outputs/flutter-apk/app-release.apk
unzip -l build/app/outputs/flutter-apk/app-release.apk | grep assets/licenses                   # six files
```

### 4a. One fix per build, one unchanging versionCode

Standing method from build 110a. `BUILD`, `versionCode` and `HOTFIX` stay put; a letter in
`version.properties` (`REVISION=a`, then `b`, then `c`) tells the builds apart.

- **Why:** builds 109 and 110 each carried five changes, both installed, both reported as
  "nothing has changed", and the reports could not be attributed to any single change. A batch
  you cannot attribute is a build that produces no information.
- **One change per letter, and the changelog entry says what was deliberately NOT changed.**
  A letter that also refactors, renames or "tidies while it is in there" breaks the method.
- **Never change `BUILD` between letters.** It is the only thing that keeps the install an
  in-place update. Bump it (and the letter goes back to `a`) only when a cycle ends.
- **110a** was the revision marker (`RevisionScrubmer`, the letter in About, a render refusal
  when the revision is blank). **110b** is the V2 eye/brow guard: the mask was never initialised
  to 1, so it blanked the swapped face, and the band was widened to cover a moving brow.
  **110c** is the shell tab `PageView`: it, not the section strip, was the pager stealing the
  horizontal drag. Tabs are tap-only now and `test/navigation_menu_test.dart` drives the drag.
  **110d** is the Video tab's duplicate preview card: the empty state was routed through
  `SideBySideViewer(comparable: false)`, which still paints headers and a splitter. Note
  that fixing `V2EyeBandMask` required updating `V2VideoFramesTest`, whose stub returned an
  identical frame and so was correctly reported as unswapped - run the Kotlin suite, not just
  `flutter test`, before every build.
- **The letters are gate-or-fix, never gate-alone:** every letter after `a` must contain a real
  fix, because the marker is already proven by then. Candidate order, one per letter:
  `b` V2 eye/brow flicker · `c` tabs vs sections swipe · `d` Video-tab duplicate preview ·
  `e` V2 "swapped" counter.
- **Build file naming:** `releases/TurboSwap-build110a-1.1.0.29a-arm64.apk`. Letters are part of
  the filename; a missing letter is a missing revision.
- **Verify the letter, not just the version:** `aapt2 dump badging | grep versionName` must show
  `1.1.0.29a` while `versionCode` still reads `110`.

### 4b. One build, no retry loop (learned the hard way on build 110)

Build 110 burned ~90 minutes on repeated restarts. The cause was never the code; it was the
order of operations and memory. These are the rules that follow from it:

1. **One command builds the APK**, and it is Flutter's, not Gradle's:
   ```bash
   source scripts/v2_build_environment.sh
   chmod +x android/gradlew          # the exec bit does not survive a toolchain restore
   flutter build apk --release --target-platform android-arm64 --no-pub
   ```
   That runs the AOT compile, the packaging, and the signing, and it prints
   `✓ Built build/app/outputs/flutter-apk/app-release.apk (36.2MB)`. Trust that line and the
   artifact on disk; ignore the Gradle/AGP/`Already watching path` warnings above it.
2. **Never pre-run `:app:compileFlutterBuildRelease` as a warm-up.** A bare Gradle AOT run can
   sit 50+ minutes with no artifact and no progress, because it is not the step that packages.
   It also leaves a `frontend_server_aot` behind that starves the next attempt.
3. **The environment must be sourced in the same shell as the build.** Without
   `JAVA_HOME=/var/tmp/turboswap-tools/jdk21` Gradle picks up JVM 11 and dies instantly with
   `Gradle requires JVM 17 or later`. That is a self-inflicted error, not a code error.
4. **Memory is the real failure mode** (1982 MB total). Before building:
   `pgrep -fa "frontend_server_aot|GradleDaemon|GradleWrapperMain"` and `free -m`; kill any
   survivor and require **> 1000 MB available**. `Gradle build daemon disappeared unexpectedly`
   means the OOM killer took it. Nothing was wrong with the code; do not "fix" anything, just
   kill the strays and run the same command once more — the AOT output is cached, so the retry
   takes ~3 minutes, not 30.
5. **Exactly one retry is allowed, and only after a clean kill.** A second failure of the same
   kind means stop and report, not try a third variation.
6. **Never run two builds at once**, and never run `flutter test` beside a build.
7. **Do not poll with sleeps.** `get_process_output(wait_for="exit")` with the 180 s cap is the
   only supported wait; a poll that expires is not a failure. Filesystem checks (`ls build/app/
   outputs/flutter-apk/`) are cheap and conclusive when they do return.
8. **Verify the artifact, not the log:** `lib/arm64-v8a/libapp.so` present,
   `aapt2 dump badging` shows the expected versionCode, `apksigner verify --print-certs` shows
   the `6beb0829…` signer, size ≈ 36 MB.
9. **The upload command takes the file:** `bash scripts/tempfile_upload.sh <apk> [hours]`.
   Without the argument it prints its usage line and exits 0 — that is not a successful upload.
   Always re-download the link and compare sha256 before handing it over.

`scripts/build_apk_ready.sh` does steps 0–3 in one run and copies the result to
`TurboSwap-build<BUILD>-arm64.apk` at the repo root. Note that its header comment still says
build 79 — the script reads `BUILD` from `version.properties`, so the comment is stale, not the
behaviour. Shipping copies are kept in `releases/` under
`TurboSwap-build<BUILD>-<versionName>-arm64.apk`. `releases/` is gitignored; only the newest is
kept.
Record any new APK's size and sha256 in the commit message or `project-notes/`.

- **One short command per step.** The owner has lost hours to long blocking commands and
  platform timeouts. Check the toolchain exists before invoking it.
- Output goes to `releases/TurboSwap-build<BUILD>-<versionName>-arm64.apk`.
- **Never add screenshots or debug files to `releases/`.**
- Binary size sanity: a correct arm64 release is ~37 MB. Far smaller means the Flutter assets
  or the native libraries did not make it in.
- Release builds are AOT. There is no `kernel_blob.bin`; to check whether code shipped, look
  for strings in `lib/arm64-v8a/libapp.so`. Absence of a string proves nothing — several
  known-present strings are not greppable. Do not conclude a feature is missing from a grep.

## 5. Do not touch

- **The accelerator list.** XNNPACK stays exactly as it is — the owner reports crashes and
  lag from it; never add a tier, never raise its thread count, never "just try it". NNAPI is
  removed on purpose (`AppSettings.kt` documents it, and a migration rewrites a saved `nnapi`
  to `auto`). No QNN, GPU or other execution provider without an explicit request for it.
- **V2 core** — inference, compositing, frame ownership — unless the owner asks for that
  specific change. An old note that no longer matches reality gets superseded in writing, not
  quietly overridden in code.
- **The licence texts** in `android/app/src/main/assets/licenses/` (six files: third-party
  notices, model licences, GPL-3.0, OpenRAIL-M, V2 Apache-2.0 + NOTICE). Deleting or
  truncating these removes attribution that is currently the project's only defence. Adding a
  model means adding its licence.
- **`LICENSE`.** The licence for the owner's own code is not chosen. Do not write one; do not
  pick MIT, Apache-2.0 or GPL-3.0 on their behalf. It is their decision.
- **`releases/`** — shipping artifacts are recorded, not cleaned up.
- **`project-notes/`** — read it, append to it, do not rewrite history. Two plans were already
  withdrawn for overriding recorded decisions (`PERFORMANCE_RESEARCH.md` header).

## 6. Honesty rules

- **Never claim a visual or performance fix works without a device report.** Compiling proves
  the code runs, not that the picture or the speed is right.
- **If the owner says something is still broken, it is still broken.** Do not re-explain it as
  fixed, and do not blame the test method.
- **Report measured numbers as measured.** If you did not run it, say so. The only real
  benchmark on record is one Snapdragon 8-series phone, one 10.2 s 720p clip, 424 frames:
  9.02 fps, 100% coverage, 0 skipped (`project-notes/BUILD_97.md`). It is not a general claim.
- **Do not state that the app is legally safe to publish**, and do not promise to avoid
  licence takedowns. Model weights, facing-swap software and copyleft components carry real
  unresolved exposure. Say what is known and what is not.
- Distinguish "I verified this" from "I believe this". Never blur them.

## 7. Distribution

- **No Play Store.** GitHub and other sites only.
- **A CHANGELOG.md entry is part of finishing a build, not an afterthought.** The About screen
  reads a changelog generated at build time from that file. Three builds shipped without
  entries (1.1.0.20-.22) and the app advertised 1.1.0.19 as the current release. Run
  `python3 scripts/check_changelog_current.py` before packaging; it fails when the version in
  `version.properties` has no matching entry. Never generate a placeholder entry to make the
  check pass.
- **One tool, one place.** A feature that renders in two tabs is a second copy to keep in step,
  and one of them always goes stale. Preflight existed in three places at once before this was
  enforced. When a tool graduates out of Lab, delete it from Lab in the same commit.
- **Standing rule (2026-12-06): every finished APK build gets uploaded to tempfile.org and the
  link is handed over in the same message.** No need to be asked. Upload from `releases/`, never
  from `build/` (which is snapshot-excluded and does not survive a turn), re-download and hash it
  to prove the link serves the right bytes, and write a record to
  `project-notes/transfer-records/`.
- Deletion is now the *exception*, not the default: delete a link only when the owner says so.
  The earlier blanket "delete every link immediately" rule was superseded on 2026-12-06. Links do
  still expire on their own after 48 h.
- Links self-expire after 48 h. Receipts for every upload live in
  `project-notes/transfer-records/`.
- The owner's GitHub account is theirs. You may read and clone; you cannot push, upload or
  maintain their repositories. Do not imply otherwise. If the repo needs to leave this
  sandbox, produce a `git bundle` and hand it over.

## 8. The Experimental Lab tab — its contract

The Lab tab (`lib/screens/lab_screen.dart`, `lib/widgets/lab_tools_sheet.dart`) exists to
answer "why did that render come out wrong" and "what does this setting actually do". It is
instrumentation, not features.

**The contract, stated in the app's own UI:** *"Nothing is rendered into the clip — these
produce images and numbers only."* Keep it. Anything in Lab must be able to report a
conclusion without touching the user's footage. If a tool wants to modify, export, or
re-encode the open clip, it does not belong in Lab.

- **Lab runs on device, from the real installed models.** Its entire value is that it does not
  need a debug build, a PC, or a cable. This is the mitigation for the "no device test
  coverage" blocker in section 9 — it closes that gap by other means. Do not turn Lab tools
  into things that only work under `flutter run`.
- Every result must be an image plus numbers, saved or copied out, so the owner can report a
  bug with evidence instead of a description.
- **A Lab tool that duplicates an existing one is a defect.** Before adding, check the list
  below.
- Lab tools are read-only with respect to settings unless the tool says otherwise in its own
  card, and any state-changing tool must leave a line in the Lab log.
- **An experiment can fail and still be shipped**, provided the failure is visible and honest.
  What must never ship is a Lab tool that reports a number it did not measure.

**Graduated out of Lab — do not re-add them to Lab, and do not mount them twice:**

- **Preflight** (`engine/LabPreflight.kt`) — reads a clip, reports what will stop a render. It
  now renders in the Video tab, directly above Render. Nowhere else.
  Read-only, cannot block a render, not called from the render path. Reuses
  `VideoSwapEngine.estimateOutputBytesForLab` so its verdict cannot contradict the render-time
  storage guard. **It may only raise "refuse" for a certain failure, never for an estimate.**
- **Drift** (`engine/LabDrift.kt`) — inert-setting list plus snapshot capture and diff. It now
  renders in Settings → Diagnostics (`lib/widgets/drift_card.dart`). Nowhere else.
  **Its `ALLOWED_KEYS` is an allowlist on purpose**: a setting added later is not captured
  until someone adds it, so nothing leaks by default. `vaultPinHash` and `devEmail` are denied
  twice (absent from the allowlist and on a deny list). `LabDriftAllowlistTest` enforces this;
  do not weaken it to make a new field appear in a snapshot.

- Still in Lab: provider self-test, provider probe, provider node trace, clear log, clear
  history, and the two per-clip tools below.
- In Settings → Storage & Setup: storage report, clear ORT cache, reopen neural sessions.
- Per-clip tools behind the flask icon in the Video and V2 tabs: mask inspector, identity
  blend sweep. They moved there because they work on the clip that is open in that tab.
- "Planned, not built": frame-accurate mouth pass — blocked because swappers only accept a
  whole aligned face, so a per-region re-run is not possible. Every mouth idea found so far is
  a whole-face change with a mouth-shaped mask.
- **Body/clothing segmentation and object erase/inpaint were considered and deliberately
  dropped.** Do not add them, and do not list them on a roadmap card. The existing maskers
  segment the face for occlusion safety; repurposing segmentation past the face is the same
  capability as nudity generation. That reasoning is already recorded in
  `lab_screen.dart` — respect it.

## 9. Definition of done before handover to automation

Do not describe the app as "features completely integrated" while any of these are open:

- **Trim is unproven.** The trim range is never rendered on hardware.
- **V2 ZIP import is fragile.** It fails on some archives with no useful diagnostic.
- **Accelerator tiers do nothing** beyond the baseline on the current build path.
- **No device test coverage.** There is no CI, no instrumentation run on real hardware, and
  nothing in the repo can self-verify a visual result.
- **The repository has no remote yet.** The owner pushes it from their own machine.

Close them, or write them down honestly in `README.md`, before an agent is given the release
job. An agent amplifies the discipline it is given; it does not supply it.

## 10. How to work

- Re-read `project-notes/` for the decision *before* writing a plan that overrides it.
- State what the current step is doing in one or two lines while working.
- Every change must compile: `flutter analyze`, `flutter test`, Kotlin
  `:app:testDebugUnitTest`, and `bash scripts/run_native_tests.sh` for the C++ engine. That
  last one was committed for months without any build step running it; it is now wired. Keep the release path warm with
  `:app:compileFlutterBuildRelease` — that is compilation, not packaging.
- Fix what is broken before adding more. Half-finished experiments go behind a flag that is
  off, or into a note. They do not land in the working tree.
- Commit before ending a session so the next one starts from a known state, and record state
  in `project-notes/V2_CURRENT_WORK.md`.
- Keep the tree clean: no dead code, no redundant files, no editor or tool state committed.
