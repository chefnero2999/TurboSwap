# NEXT BUILD — hard plan (post-120)

**Baseline locked:** build **120 / 1.1.0.39** — 36,784,067 B · sha256 `0aae02b5…7f4ba28`.
Target: **build 121 / 1.1.0.40**.
Decided: **six items, all in one build.** No split builds, no re-proposing.

Each item below has: what the owner said, the confirmed cause with file/line, the exact change,
the tests that prove it, and the trap that will bite if done carelessly.

---

## The six, in the order they should be built

| # | Item | Size | Risk | Blocked on |
|---|------|------|------|-----------|
| 1 | V2 cancel actually cancels | tiny | low | nothing |
| 2 | Video-tab preview gets real transport controls | small | low | nothing |
| 3 | Slider percentages match track positions | small | low | **D1 = D1-a, decided 2026-11-22** |
| 4 | V2 render survives background / screen-off | medium | medium | nothing |
| 5 | Turned-face forehead fix — verify it landed | small | low | owner test |
| 6 | **Remove FLAG_SECURE from the gallery tab** | tiny | low | nothing |

### Explicitly NOT in this build (say so in the changelog, do not quietly drop)

- **Low-opacity look** — blocked on `target.png` from the blend dump. A measurement away, not a
  guess away. Do not touch `V2ColorMatch` or the protection multiply in 121.
- **V2 accelerator choice (XNNPACK/NNAPI)** — the only remaining true speed lever, but it needs
  its own measurement round. Separate build.
- **Mouth restoration**, **optical flow in V2**, **app-wide performance panel**,
  **multi-source streaming decode**, **full-frame-copy/ROI blending**, **battery/thermal** —
  all still open, all later.

---

## 1. V2 cancel actually cancels

**Owner:** *"Once you try to cancel (pure cancel) it doesn't cancel and just stay greyed out
forever."*

**Confirmed cause.** `MainActivity.kt`, `"cancelVideo"` branch (~line 849):

```kotlin
val active = v2VideoJob != null
if (active) {
    v2CancelDuringSave = v2VideoProgress["phase"] == "saving"
    v2VideoJob?.cancel()                       // coroutine cancel only
    uiScope.launch { repeat(6) { delay(1200); ... job.cancel() } }
}
```

It never calls **`v2StopRequest?.request()`**. That flag is the cooperative stop every frame loop
polls: `V2VideoJob.kt:193` — `if (stop.isRequested() && frameCount >= 2) throw V2StopAtFrame()`.
`stopAndSaveVideo` a few lines above does call it, which is why partial-save works and cancel
doesn't.

Coroutine cancellation cannot rescue this: the job runs inside `V2VideoDecoder.decode(...)`, where
`MediaCodec.dequeueOutputBuffer` blocks for seconds and the cleanup block is `NonCancellable`. The
file's own comment at line 191 says it: *"Controlled stop is deliberately not coroutine
cancellation: the encoder must drain and the muxer must finalize."* `V2StopRequest` exists for
exactly this.

**Why the button looks permanently greyed out.** `cancelVideo` returns `{requested:true}`
instantly → Dart sets `_cancellingVideo = true` → button shows "Cancelling…" and is disabled →
render continues to the end → `_cancellingVideo` is cleared only when the `renderVideo` future
returns (`_renderVideo`'s `finally`). On a 14.5 s clip at ~1.2 s/frame that is minutes.

**Change.**
1. In `"cancelVideo"`, call `v2StopRequest?.request()` alongside `cancel()`. Keep `cancel()` as a
   secondary nudge, not the primary mechanism.
2. Separate "cancel" from "stop and save part" **where the result is built**, not in the stop
   mechanism — both paths currently pass through the same `V2StopAtFrame` → `partial = true`.
   Pure cancel must discard the partial (`V2PrivateVideo.close()` deletes it); stop-and-save must
   keep it. Use `v2CancelDuringSave`-style intent flag set by the branch, read at the result site.
3. If `frameCount < 2` when cancel lands, it should cancel immediately without throwing
   `V2StopAtFrame` (the `&& frameCount >= 2` guard means a 1-frame render ignores the flag).

**Tests.** JVM: `V2StopRequest` is set by the cancel branch (extract the branch body into a
testable function — do not test through the MethodChannel). A state test that cancel → result is
`cancelled`, not `partial`. Robolectric/instrumentation not required for the flag itself.

**Trap.** Do not delete the partial in the `finally` block — `V2VideoJob`'s `finally` currently
nulls `v2VideoJob`/`v2StopRequest` and sets `v2RenderBusy=false`; make sure the cancel flag is
cleared there too or the next render inherits it.

---

## 2. Video tab: real transport controls on the preview

**Owner:** *"post rendering or partial cancelling or target video loading there's no such video
player buttons to stop the video from continuously playing in loop."*

**Confirmed cause.** `lib/widgets/side_by_side_viewer.dart`:

```dart
InlineVideoPlayer(
  source: videoSource, loop: true, autoPlay: true,
  expandable: false, chromeless: true,   // <- no transport, no fullscreen, loops forever
)
```

and `lib/screens/video_swap_screen.dart` sets `onTap: !_running && hasOutput ? _playOutput : null`
— so after a render a tap **navigates away** instead of pausing.

**Change.**
1. `SideBySideViewer`: add `showTransport` (default false to keep V2's photo path untouched) and
   when set, render `VideoTransportBar` under the picture area instead of `chromeless: true`.
   `VideoTransportBar` already exists and its API is `ready/playing/muted/positionMs/durationMs/
   onTogglePlay/onToggleMute/onSkip/onSeek/onSeekEnd` — it is what `V2VideoPlayer` uses.
2. `InlineVideoPlayer` already exposes `pause`/`play` on its channel (`invokeMethod('pause')`,
   `invokeMethod('play')` at lines 90/93). Reuse them; do not add a new player.
3. Drop `onTap: _playOutput` on the *picture* for the idle/post-render state. The "Play" button
   already exists in `_previewStatusOverlay`. Replace the tap-to-continue-in-player with the
   transport bar; keep full-screen reachable from the transport bar (it has an expand control).
4. **Keep `loop: true`** but make it pausable — the owner's complaint is "no way to stop", not
   "it loops". If he later says looping itself is the problem, that is a second decision (D2).

**Tests.** `side_by_side_viewer_test.dart`: transport present when `showTransport: true`, absent
when false; pause toggles the channel method; the previous `findsOneWidget`/`findsNWidgets(2)`
pane-count tests still pass (transport must not add a third image).

**Trap.** The `Expanded` inside the preview Column is the only flexible child (build 120's height
fix). Adding a transport bar row **under the picture** is fine; adding another `Expanded` is not —
the clip row already hides itself below 450 px box height, and transport is ~40 px. Re-measure the
450 threshold.

---

## 3. Slider percentages match slider positions

**Owner:** *"1 thing can at 65% on slider but the just below slider at 65% will be just further or
backward to the above one."*

**Confirmed cause.** `_slider()` in `video_swap_screen.dart:2508-2542` prints
`'${(val * 100).round()}%'` (line 2530) from the raw value, while the `Slider` itself is given
`min`/`max` and positions its thumb at `(val - min) / (max - min)`. **Three** sliders have shifted
ranges, not two:

| Slider | min | max | shown at left end |
|---|---|---|---|
| Anti-Mosaic Smoothing | 0.00 | 1.00 | 0% |
| Identity Blend | **0.35** | 1.00 | **35%** |
| Skin Color Match | 0.00 | 1.00 | 0% |
| 3D Relight Match | 0.00 | 1.00 | 0% |
| Edge Feather | **0.15** | 1.00 | **15%** |
| Mask Expand / Shrink | **−0.25** | 0.25 | **−25%** |

**✅ D1 DECIDED 2026-11-22 — owner answered "D1 a". Build D1-a. No longer blocked.**

**Chosen: D1-a — the number follows the thumb.** (D1-b, showing the real value + range, was
offered and rejected; do not revisit.) D1-a was recommended *with* the Mask Expand centre-origin
half, and the owner answered "D1 a" to that recommendation — so **both halves ship**.

**Exact change — `_slider()` in `video_swap_screen.dart` only:**

1. Replace the label at line ~2530 with a track-position percentage:
   ```dart
   '${((val - min) / (max - min) * 100).round()}%'
   ```
   (`_slider` already receives `min`/`max` with defaults 0.0/1.0, so no signature change and no
   call-site change is needed for the five normal sliders.)
2. **Mask Expand / Shrink is bipolar** (−0.25 … +0.25 around 0). Give `_slider` an optional
   `bool bipolar = false`; when true print a signed percentage of the half-range:
   ```dart
   final signed = (val / max * 100).round();
   '${signed > 0 ? '+' : ''}$signed%'
   ```
   so the centre reads `0%`, left end `-100%`, right end `+100%`. Pass `bipolar: true` from the
   one call site at line ~1563. Reason: "no expand/shrink" is the *centre* of that slider, and a
   plain track-position mapping would label the true neutral position as "50%" with no hint that
   50% is the no-op.

**Resulting labels at the far-left end (what the owner should see after the fix):** every slider
reads `0%` except Mask Expand, which reads `-100%`; Mask Expand at the centre reads `0%`.

**Value flow must not change.** `onChanged` still receives the raw `val` in engine units; only
the printed string is derived from `min`/`max`. `_antiMosaic`, `_identityBlend`, `_skinMatch`,
`_relight`, `_feather`, `_maskExpand` keep their existing ranges and defaults. Verified
`AppSettings.kt:55-61` at build 120 — defaults are antiMosaic **0.65**, identityBlend **1.0**,
skinMatch **0.94**, relight **0.85**, feather **0.78**, maskExpand **0.0**. Do not round or clamp
`val` before passing it on.

**What changes on screen at the shipped defaults** (only two labels move; the other four were
already honest):
| Slider | default | old label | new label |
|---|---|---|---|
| Anti-Mosaic Smoothing | 0.65 | 65% | 65% |
| Identity Blend | 1.00 | 100% | 100% |
| Skin Color Match | 0.94 | 94% | 94% |
| 3D Relight Match | 0.85 | 85% | 85% |
| **Edge Feather** | 0.78 | 78% | **74%** |
| Mask Expand / Shrink | 0.00 | 0% | 0% (centre, bipolar) |

So the visible correction is Edge Feather 78% → 74% at defaults, plus Identity Blend correctly
reading 0% at its left stop instead of 35% once dragged. No existing test asserts any of these
strings (`grep "%'" test/` is empty), so nothing breaks.

**Tests.** Extend `video_quality_defaults_test.dart` or add `slider_percent_test.dart`: for each
of the six sliders, the printed percentage equals the thumb's fraction of the track; Mask Expand
shows "0%" at its centre.

**Trap.** `_relight`, `_feather`, `_maskExpand` are also sent to the engine — changing the
*displayed* number must not change the *value* passed in. Assert the engine args stay identical.

---

## 4. V2 render survives background / screen-off

**Owner (question):** *"does our app run in background if we go to launcher while keeping the app
open or turn the screen off? Like is there any performance increase if we do this?"*

**Answer already given, from code:** no performance increase — nothing in Android runs an app
faster in the background. Screen-off **stalls** the render because the app holds no `WAKE_LOCK`
and no `FLAG_KEEP_SCREEN_ON`. Video tab has a real foreground service
(`SwapForegroundService`, `foregroundServiceType="dataSync"`); **V2 has only a best-effort
notification**, and its own text says "keep the app open".

**Confirmed causes.**
- `V2RenderNotification.kt` — plain `NotificationManager.notify()`, docstring: *"Best-effort
  progress notification only. The activity still owns the V2 job."*
- `MainActivity` `uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)` — process
  scoped, not cancelled in `onDestroy`, but that is an accident, not a guarantee.
- `V2SelectionStore` is activity-owned and closed on destruction.
- `grep takePersistableUriPermission` → **0 occurrences repo-wide**. Pickers use
  `ACTION_OPEN_DOCUMENT` (MainActivity lines 396, 495, 638, 914, 940, 1386) without
  `takePersistableUriPermission`, so across process loss the job may lose input access.

**Change (minimum that is honest).**
1. Give V2 a foreground service for the duration of a render. **Reuse `SwapForegroundService`** —
   it already has start / updateProgress / stop; this is wiring, not new machinery. If the type
   needs to differ, note Android 15+ `mediaProcessing` has a 6h/24h allowance and requires
   `onTimeout` handling; `dataSync` is the current declared type and is what the Video tab uses.
2. Call `takePersistableUriPermission` in every picker result (read only, only the flags the
   provider returned), and release it when no job or selection needs it.
3. Acquire a **partial wake lock** for the render so screen-off does not stall it. Nothing in the
   app holds one today.
4. Keep the "keep the app open" text only if 1–3 are NOT done. If they are, remove it.

**Tests.** JVM: service start/stop ordering, wake lock acquired and released on every exit path
(including failure/cancel). Instrumentation: activity recreate mid-render; background/foreground;
screen off. **No claim of "works in background" without the device check** — the design doc
(`V2_BACKGROUND_SERVICE_HANDOFF_DESIGN.md`) sets that gate explicitly.

**Trap.** Do not move the job wholesale into the service in one step — the design doc lists five
obstacles (URI grants, selection store, live-preview ownership, cancel-vs-partial, gallery report
transaction). **Do the foreground-service + wake lock + URI permission subset** and label the rest
unfinished. That subset is what the owner actually feels.

---

## 5. Turned-face forehead fix — verify, don't re-fix

**Owner (build 120):** *"4th and 5th ss you can see face glitching itself off and forehead is
worse."*

**Already changed in 120** (not yet verified on a device): `VideoSwapEngine.kt` ~line 1601 adds
`|| profileTag != null` to `needNeuralKeyframe`, so a landmarks-**completed** profile pose forces
a real neural pass instead of warping a cached patch onto invented landmarks. Measured landmarks
still reuse. Test: `ProfileKeyframeAlwaysRendersTest`.

**What this item actually is:** confirm 120 fixed it, and if the forehead is still wrong, the next
suspect is the **mask taper / edge feather** (the taper was widened to 0.51… and the forehead is
where the feather band sits widest on a turned face), *not* tracking. Do not guess — check the
`logicTag` in the render report: if turned frames now say "Profile Keyframe", the tracking path is
exonerated and the next fix is the feather.

**Cost:** ~0 if it's fixed. This item exists so the build doesn't get credited for something
unverified, and so the next step is pre-decided.

---

## 6. Remove FLAG_SECURE from the gallery tab

**Owner (2026-11-22):** *"Add remove flag secure from gallery tab into the next_build_plan md"* —
after finding he could not screenshot his gallery to prove two renders came from the same video.

**Confirmed cause, file/line:**
- `lib/screens/gallery_screen.dart:69` — `_syncSecureScreen()` calls
  `EngineBridge.setSecureScreen(widget.isVisible && !_lockActive)`, and again on
  `dispose()` at line 74 (`setSecureScreen(false)`).
- `lib/services/engine_bridge.dart:1157-1159` — `setSecureScreen(bool)` → channel
  `invokeMethod('setSecureScreen', {'secure': secure})`.
- `android/app/src/main/java/com/neroturbo/swap/MainActivity.kt:1350-1357` — the handler,
  `window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)` / `clearFlags`.

Nothing else in the app sets it. `grep -rn "FLAG_SECURE"` across `lib/` and `android/` returns
only those three sites, so this is the entire scope.

**Irreversible consequence, stated before acting:** FLAG_SECURE is what stops the Android
**recent-apps thumbnail** of the gallery and blocks screenshots/screen recording of vault items.
Removing it means any screenshot, recorder or screenshot-capable accessibility service can
capture whatever the gallery is showing while it is open — including a vault item after unlock,
and the PIN entry field if `_lockActive` is false at that moment. The vault PIN, the encryption
and the locked state (`gallery_screen.dart:677`, `_lockActive` → "Vault Locked" card) are all
untouched; only the OS-level capture block goes. Owner has been told this and has decided.

**Exact change — smallest correct form:**
- Option A (recommended, matches the request literally): stop calling `setSecureScreen(true)` in
  `_syncSecureScreen()`; leave the channel handler in `MainActivity.kt` alone so nothing else
  breaks, and keep `dispose()`'s `setSecureScreen(false)` so no stale flag can survive
  navigation. Result: the gallery tab is screenshot-able; every other tab was already
  unprotected, so the app's capture posture becomes uniform.
- Option B: delete the channel method and the Dart helper too. More dead-code hygiene, more
  surface to break, no behavioural difference. **Do not do B** unless something else wants the
  channel gone — it also removes the only way to re-enable a capture block later.

Needs a `lib/screens/gallery_screen.dart` edit only (1 line + comment). Nothing in Kotlin changes
under Option A.

**Tests:**
- Existing Flutter suite must still pass (`flutter test`, 121 tests at build 120) — there is no
  test asserting the secure flag today (`grep -rln secure test/ tests/` is empty), so this will
  not break anything, and it also means **nothing proves the removal**.
- Add one widget test if cheap: `GalleryVaultScreen` builds and `EngineBridge.setSecureScreen` is
  not invoked with `true`. If a mock channel is awkward, skip the test and verify on device:
  open gallery, take a screenshot, confirm it saves. **Device verification is the real gate for
  this item** — the build box cannot see FLAG_SECURE.

**Traps:**
- Do not also remove the `dispose()` reset — a stale FLAG_SECURE from a previous gallery visit
  would then persist over the whole app and be blamed on some other screen.
- `_syncSecureScreen()` has **four** call sites, not two — `gallery_screen.dart` lines 55
  (`initState`), 64 (`didUpdateWidget`), 97, and 809. Emptying the body is safe (all four keep
  compiling); deleting the method means fixing all four. Do not half-delete it. Line 97 and 809
  are both checked: 97 is `_unlockPin()` (fires *after* `_unlocked = true`, so the flag is not
  what hides the PIN pad) and 809 is the "lock" vault action. Safe to leave calling an emptied
  body.
- Do not touch `_unlocked` / `_lockActive`: the PIN gate is a separate mechanism and is not part
  of this item.
- The item is *not* a fix to the provenance gap — that is Appendix A.1, still open, and removing
  FLAG_SECURE only lets him screenshot next time.

**Cost:** ~1 line in Dart + a comment. Changelog line: "Gallery tab can now be screenshotted."

---

## Owner decisions needed before/while building

- **D1 — ANSWERED 2026-11-22: "D1 a"** — slider percentages show **track position**. Item 3 is
  unblocked. (D1-b, real value + range, was rejected; do not revisit.)
- **D2** — should the Video-tab preview loop at all, or play once and stop? (not blocking; default
  keep looping but pausable)
- **D3** — `target.png` from the blend dump: still needed for the low-opacity item, which is **not**
  in this build.

---

## Build recipe that works (do not re-derive)

1. `bash scripts/v2_restore_build_tools.sh` after any sandbox reset (~2 min, cold Gradle cache
   costs another ~2.5 min of `gradlew help`).
2. `-Xmx640m` + `kotlin.compiler.execution.strategy=in-process` in **`android/gradle.properties`**
   (the project file overrides `/var/tmp/turboswap-gradle/gradle.properties`).
   **Never** `-Xmx900m` with a separate Kotlin daemon: 1.4 GB heap ceiling + 750 MB Flutter AOT on
   a 1,982 MB box is a guaranteed `oom-kill` (`dmesg` confirms).
3. `dmesg | tail` before blaming the compiler. `pkill -9 -f dartaotruntime` before every build.
4. The **first** `assembleRelease` after a cold start usually dies; the second passes in ~2m30s.
5. Verify the **APK**, not the tree: `aapt2 dump badging`, `apksigner verify --print-certs`,
   `unzip -l | grep -c '\.onnx'` (must be 0), and
   `unzip -p apk assets/changelog.json` (generated — never hand-edit).
6. `scripts/check_changelog.sh` must pass before building; header shape is
   `## [ver] - Build N — YYYY-MM-DD (title)`.
7. Never `gradlew :app:testDebugUnitTest` on this box — it hangs and eats 1.4 GB. Use
   `scripts/fast_native_tests.sh` and class-scoped Robolectric runs.
8. Upload to tmpfiles (owner's choice), download it back, hash-match, then delete local.
   **tmpfiles links expire within hours.**

---

# APPENDIX A — SAME-CLIP A/B (owner-supplied reports, 2026-11-22)

Both reports are the **same 12 s clip, same source photos**, from build 120. This is the honest
side-by-side that was missing, and it changes the speed story. Not in build 121; read before
planning build 122.

## The headline numbers

| | Video tab | V2 | ratio |
|---|---|---|---|
| frames | 187 (partial, cancelled) | 362 (complete) | — |
| wall time | 307.92 s | 92.451 s | — |
| ms/frame | **1,647** | **255** | **6.45×** |
| fps | 0.61 | 3.92 | — |
| full 12.07 s clip, projected | **~596 s** | **92 s** | — |

So the Video tab is not "slow as a turtle" by a little — it is ~6.5× per frame, and on his 12 s
clip that is ten minutes against one and a half.

## Where the Video tab's time goes

- 78 neural refreshes of 187 frames = **41.7%** (keyframeInterval 3 would give 33%; the extra is
  motion/expression keyframes).
- `Swap 2,699 ms (182f)` was the average over patch frames from the build-120 screenshot. At
  ~2.7 s per refresh, 78 × 2.7 s ≈ **210 s of the 307.92 s** — two thirds of the render.
- The remaining 109 reuse frames cost ~895 ms each, not the 72 ms the 435-frame run averaged.
  **That is the surprise: the reuse path is also expensive in this configuration.**
  Suspect (NOT yet proven): `skinMatch: 1`, `relight: 1`, `feather: 1` are the default for this
  tab, and `nativeGenerate`/`nativeBlendNeuralPatchEx` run full-frame blend with those at 1.0.
  Needs the stage timings below before anyone touches it.

## Where V2's 92.45 s goes (it reports its own subtimings — this is the good part)

| stage | time | % of 92.45 s | per frame |
|---|---|---|---|
| detection | 26.04 s | 28.2% | 71.9 ms |
| — ML Kit call | 25.12 s | 27.2% | 69.4 ms |
| processing | 42.06 s | 45.5% | 116.2 ms |
| — model inference | 23.21 s | 25.1% | 64.1 ms |
| — blending | 11.96 s | 12.9% | 33.0 ms |
| decode/other | 13.73 s | 14.9% | 37.9 ms |
| — pixel conversion | 11.26 s | 12.2% | 31.1 ms |
| encoding | 3.59 s | 3.9% | 9.9 ms |
| setup | 4.68 s | 5.1% | 12.9 ms |

**V2's model inference is 64 ms/frame. The Video tab's single patch is ~2,700 ms — 42× one V2
frame.** That is the whole difference, and it is not a tuning problem: the legacy tab runs
`hififace_unofficial_256.onnx` (a ~200 MB generator) while V2 runs `dynamic_swap.onnx` (376 KB)
against predicted weights. Different architecture, ~40× different cost.

## What that means for "make the Video tab faster"

Ranked by honest expected gain:

1. **Swapper choice is already exposed, but not where he looked.** `activeSwapper` lives in
   **Settings** (`settings_screen.dart:507`), not on the Video tab, and defaults to `auto` →
   hififace. `simswap_256` and `hyperswap_1a` are in the catalog. **Unverified**: whether either
   is materially faster on this phone — that is a 3-render measurement, not a claim. This is the
   only lever with a plausible 2× and it changes the face model, so it is a quality trade he must
   judge.
2. **Quantized swapper variant**: `hififace_256_int8.onnx` is in `acceptedAliases`, but
   `ModelHubManager` declares `mirrorQuantizedFile` and never resolves it — `resolveInstalledFile`
   only walks `acceptedAliases`. If the int8 file is present it *would* be picked up, because it
   is in the alias list; nothing downloads it deliberately though. Unverified speed/quality.
3. **The reuse path** (~895 ms/frame here vs 72 ms in the other run). Needs measurement of
   `nativeGenerate` with `skinMatch/relight/feather` at 1.0 before any change. Do not lower them
   blind: `relight` off breaks scene lighting, `skinMatch` off reintroduces the colour seam —
   both were trade decisions already documented in `PERFORMANCE_RESEARCH.md`.
4. **Threads**: both runs used 4. The Video tab exposes `onnxThreads`; V2 exposes `modelThreads`.
   Neither has been swept on this phone. Cheap to measure, may be worth 10–20%.

## The measurement gap that blocks all of the above

`NeuralFaceEngine.runSwapPatchWithRawEmbedding` already times the patch in four stages
(`warp / prep / run / read`, plus `mask`) and stores them in `lastStages`, exposed as
`lastStageTimings()`. **Nothing calls it** — `grep` in `MainActivity.kt` and in `lib/` returns
zero. `NeuralSwapPatch.swapMs` carries only the total.

Surfacing those four numbers into the Video tab's `[Stats]` block is a small change and it is what
turns "2,699 ms" into "warp X, prep Y, inference Z, read W". **Recommend promoting this into build
121** if there is room — it is the difference between measuring and guessing, and the last three
attempts at this were guesses.

## Also worth noting from the two reports

- Video: `baseMatchPct 0.77` vs `swapMatchPct 85.16` — the metric is on, but these two numbers on a
  187-frame render are not comparable to V2's coverage %.
- V2: 358 of 362 frames swapped = **98.9% coverage**; Video cancelled at 187 so its coverage is not
  comparable.
- Video `maxResolution: 1920` on a 720×1280 source is a no-op (source is smaller), but on a 1080p
  source it would be a real cost. Worth checking the default.
- V2 reported `Preview updates: 77` and `Preview thumbnail work: 792 ms` — the live preview costs
  ~0.8 s over the whole render. Cheap, and it is what makes the V2 render watchable.

## A.1 — Provenance: the pairing cannot be proven from the reports

Owner wanted a screenshot of the gallery to show both results came from the same video. He
**cannot**: the gallery sets `FLAG_SECURE` on purpose —
`gallery_screen.dart:69 _syncSecureScreen()` → `EngineBridge.setSecureScreen` →
`MainActivity.kt:1353 window.addFlags(FLAG_SECURE)`. Screenshots of any vault item are blocked
by design. **Owner has now decided that block comes out — see item 6 above.** Until 121 ships,
the observation stands: the screenshots he wanted were impossible on 120.

But the reports could not have proven it either. Checked field by field:

| field | Video-tab meta | V2 report |
|---|---|---|
| input filename / URI | **absent** | **absent** (deliberately: `V2RenderReport` "never accepts a path, URI") |
| input file hash | **absent** (no sha/md5 anywhere in `VideoSwapEngine`) | **absent** |
| input duration | **absent** (only `savedDur` = *output* pts) | `Input duration (ms)` |
| input size | **absent** (only output `outW/outH`) | `Input size (before rotation)` |
| source photo count | **absent** (no `sourceCount` in `VideoSwapEngine` at all) | `Source photos` |

So "same 6 photos, same clip" rests on the owner's word, not on the artifacts. That is
acceptable — he was there — but nobody should claim the reports prove it.

**The one corroboration that does exist** (weak, honest): Video output was `720×1280`;
`computeOutputDims` aligns to 16 (`VideoSwapEngine.kt:819`), so any source in 712–727 ×
1272–1287 lands on 720×1280. V2's `716×1274` falls inside both bands — consistent, but a plain
720×1280 source is equally consistent. Duration: 362 f / 12.07 s = 29.99 fps; Video `trimEnd
12166 ms`. Both ~12.1 s. Suggestive, not proof.

**Also: the two outputs are not the same video.** The Video render was cancelled at 187 of ~362
frames — about 6.2 s of the 12.07 s clip. That is why the comparison has to be **ms per frame**,
not totals. He cancelled it because of the time consumption, which is itself the complaint.

**Next time, cheap and worth having:** write the same four provenance fields into *both*
reports — input longest-side, input duration ms, source count, and a short hash of the input
file name. Video needs all four; V2 needs the hash + name. Small, no quality cost, no behaviour
change. Candidate for 121 **only if** D1 lands first; otherwise it waits for 122 with the rest
of Appendix A.

## Owner feedback 2026-12-14 (build 121) — player layout and target removal

1. **Player controls misplaced on both tabs.** Video tab: transport row (pause / replay / slider / time / volume) sits on top of the Before panel, and the After-side time readout is clipped under the volume icon. Status/Engine tabs: the Before | After | Side by side chips float over the "Approximate sync… not a live render preview" caption.
2. **Video tab has no remove-target control.** V2 has "Remove clip" under Target video; `video_swap_screen.dart` has no equivalent (no "Target video" / "Remove clip" string found).
3. **Owner's proposal (accepted for planning):** make the Video tab use the V2 player and preview layout: same transport bar (`VideoTransportBar` / `InlinePlayerController`), same Before | After | Side by side chip row above the preview, caption below, same fullscreen corner icon position. Also fix the V2 tab's own overlap: fullscreen icon covers the After panel corner, and the caption is partly hidden under the controls.
4. Facial-appearance feedback from the owner is coming in the next replies (separate item).

## Correction 2026-12-14 — V2 tab (owner's follow-up)
- The V2 tab is not the reference layout. On the 9:18 screenshot the caption "Approximate sync; before audio only. Not a live render preview." is clipped: its top half sits behind the bottom edge of the rendered-video card, so the words are cut off.
- Source: `lib/widgets/v2_video_player.dart:512` renders that caption. Fix the card height or move the caption out of the clipped area; do not just shrink the text.
- Also check the V2 time readout and the fullscreen icon overlap noted above.

## Build 122 work in progress (2026-12-14) — UNVERIFIED
- DONE (edit only, not compiled): V2 preview clipping fix.
  - `lib/widgets/v2_video_player.dart`: picture is `Expanded` inside a `mainAxisSize.max` Column (was a fixed 16:10 AspectRatio); caption/chips/transport sit outside the picture.
  - `lib/screens/v2_swap_screen.dart` `_videoBody`: preview box is now `SizedBox(height: 46% of screen)` instead of `ConstrainedBox(maxHeight: 38%)` + clip; the 38% cap was clipping the sync caption.
  - Backups of the pre-edit files: `/tmp/v2vp.bak`, `/tmp/v2ss.bak` (tmp, not persistent).
- NOT DONE: Video tab copy of the V2 layout (chips above preview, transport below picture, caption below, Remove target control). Needs its own pass in `video_swap_screen.dart` `_previewStatusOverlay` / `showClipRow`.
- BLOCKED: Flutter SDK not present in the sandbox (`flutter`/`dart` not found, `/var/tmp/turboswap-tools` empty). No `flutter analyze`, no `flutter test`, no release build, no device check have been run on these edits.

## Owner decisions 2026-12-14 (build 122) — recorded
- **Optical Flow 5pt: REMOVE as a feature and as code.** Done in Dart (not compiled): Video tab chip + description removed, `_opticalFlowTracking` field removed, bridge call hard-coded `opticalFlowTracking: false`, recipe/profile/strict paths cleaned, Settings "Video face tracking" switch removed.
  - PENDING (needs a compile, do not skip): Kotlin `VideoSwapEngine.kt` ~1466 `trackingOn` branch and ~1473 `nativeTrackKps5OpticalFlow` call; `NativeEngine.kt` ~110 external decl; `native_bridge.cpp` ~864 JNI; `relight_and_blend.cpp` ~1193 + `.h` ~125 `trackKps5OpticalFlow`; `AppSettings.kt` `videoFaceTracking` (~88, 207, 344, 432) and its doc comment; `engine_bridge.dart` `videoFaceTracking`; `MainActivity.kt` ~1797 arg; tests that reference the flow path.
- **4-Tap Fast GLES and ArcFace Re-Lock: stay, default ON.** Done in Dart: `_identityReLock` now defaults true, recipe default true. `fast4TapShader` was already default true.
- **Neural patch reuse limit default 5 frames, Video tab and Settings.** Done: Video tab initial value 5, Fast profile 5 (text updated), Settings default `defaultVideoKeyframe` 5 in AppSettings.kt, engine_bridge.dart default 5. Slider max stays 6.
- Backups before this edit: `/tmp/vss_pre_122.bak`, `/tmp/ss_pre_122.bak`, `/tmp/eb_pre_122.bak`, `/tmp/as_pre_122.bak` (tmp, not persistent).
- NOT COMPILED. No analyze, test, or build has been run (no Flutter SDK in the sandbox).
