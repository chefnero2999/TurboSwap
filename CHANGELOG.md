# Changelog

Two copies of this must stay in step:

1. **In the app** — `android/app/src/main/assets/changelog.json`, read by `MainActivity`'s
   `getAboutInfo` and rendered by `lib/screens/about_screen.dart` (current release card, then
   collapsed previous releases).
2. **Here** — readable without building anything.

Run `bash scripts/check_changelog.sh` before every release build. It fails the build if
`version.properties` names a version with no matching entry, or if the entry's build number
disagrees. That guard exists because builds 112 and 113 shipped with nothing added here, so
`1.1.0.32` reported a newest release of `1.1.0.29d` in About.

---

## [1.1.0.45a] - Build 134a — 2026-12-16 (GitHub hygiene, license & version sync)

- Untracked `.android/debug.keystore` from Git and added `build_*.log` to `.gitignore`.
- Synced `pubspec.yaml` version to `1.1.0+134`.
- Added `material_ui` to `THIRD_PARTY_NOTICES.txt` and aligned `README.md` / `GITHUB_READY.md` with the Apache-2.0 `LICENSE`.

## [1.1.0.45] - Build 134 — 2026-12-15 (V2 render cancel and V2 face lock enable)

- V2 Cancel: when the native side reports nothing was rendering, the Cancelling state is cleared.
- V2 Cancel: if the render does not confirm a stop within 20 s, the button becomes "Release screen", which frees the tab. The output may be partial.
- V2 Choose face: enabled from the video duration in either durationMs or durationUs. The native snapshot sends durationUs only.
- V2 Choose face picker receives the video duration, so its frame scrubber has a range.
- Face lock behaviour is unchanged from build 133: identity match, up to three faces, the frame is unchanged when no locked face is present.

## [1.1.0.44] - Build 125 — 2026-12-15 (The whole preview is 30% of the screen on both tabs)

Your feedback on the preview size, in one build.

- **The whole preview block is 30% of the screen height on both tabs.** That covers the picture,
  the transport bar, the Before / After / Side by side chips, the sync caption and the side-by-side view.
- **The empty states use the same 30%.** The V2 "Tap to choose a target video" box no longer takes
  half the screen.
- **"Change" and "Remove clip" stay below the preview,** outside the 30%, on the Video tab.

## [1.1.0.43] - Build 124 — 2026-12-15 (The video picture is 30% of the screen, and the controls sit below it)

Your feedback on the 45% layout, in one build.

- **The video picture is 30% of the screen height on both tabs,** for playing and for Side by side.
  The transport bar, the Before / After chips and the caption sit below it, outside the 30%.
- **V2's picture is no longer in a fixed box** with empty space under it. The controls follow the picture.
- **Remove clip stays visible on the Video tab** at the new height.

## [1.1.0.42] - Build 123 — 2026-12-14 (The preview is 45% of the screen, and nothing sits on top of anything)

Layout fixes for the Video and V2 tabs after the build 122 test.

- **The preview takes 45% of the screen on both tabs.** On V2 the picture now fills that space, so
  the empty band under it is gone.
- **The sync caption no longer runs into the section tabs** on the Video tab.
- **"Remove clip" is visible on the Video tab again.** At the smaller preview height it was hidden,
  and so was the button.
- **On V2, "Remove clip" sits under the Target video button** instead of at the screen's right edge.
- **The V2 title has its left margin back.**
- **The strict-quality description no longer mentions optical flow,** which was removed in build 122.

## [1.1.0.41] - Build 122 — 2026-11-22 (Optical flow is gone, the Video tab looks like V2, and the Lab tells the truth)

Your feedback from the 121 test rounds, in one build.

- **Optical Flow 5pt is removed.** It was faster, but it drifted and glitched on micro-movements
  and face shifts. It is gone from the Video tab, from Settings, and from the engine code.
- **ArcFace Re-Lock and 4-Tap Fast GLES stay on by default.**
- **The neural patch reuse limit defaults to 5 frames**, on the Video tab and in Settings.
- **The Video tab uses the V2 layout.** The Before / After / Side by side chips sit above the
  picture, the transport bar sits under it instead of over it, and the sync caption sits under that.
- **V2's sync caption is no longer clipped** behind the video card.
- **The Video tab has a labelled "Remove clip" button**, matching V2. The small X in the header stays.
- **The Lab's stage timings are real for the default swapper.** Before this the self-test printed
  "the model is not the bottleneck" from timers that were never written. It now prints the stage
  split only when it was measured, and says so when it was not.

## [1.1.0.40] - Build 121 — 2026-11-22 (Cancel really cancels, the preview has transport controls, and the slider numbers tell the truth)

Six things, all of them reported by you.

- **V2's cancel button actually cancels now.** It was only setting a coroutine flag. The render runs
  inside a decoder `dequeueOutputBuffer` and an encoder drain that hold the coroutine for seconds,
  and its cleanup block is `NonCancellable` - none of them ever saw the flag, so the button sat on
  "Cancelling…" until the render finished on its own. The cooperative stop that `stopAndSave`
  already used is now requested too. Inside-out: that same stop is what makes stop-and-save work,
  so the two paths were sharing one mechanism and a cancelled render was being kept as a partial.
  **Cancel now discards; stop-and-save still keeps the partial.** The intent flag that separates
  them is set by the cancel branch and cleared on every exit path.
- **The preview has real transport controls.** The clip looped forever with no way to stop it -
  the only control was tapping the picture, which opened the external player for a finished
  output. There is now a play/pause, ±10 s, a seek bar, a time readout and a mute button, driving
  the same player the picture uses. The tap-to-open-external-player is gone from the picture.
- **Slider percentages match the thumb.** The label was the raw value x 100 while the thumb sits
  at `(value - min) / (max - min)`, so three sliders with a shifted range disagreed with their own
  track: Identity Blend starts at 0.35, Edge Feather at 0.15, Mask Expand at -0.25. Two sliders
  both reading "65%" sat at different places. Every slider now reads 0-100% of its track, and
  **Mask Expand / Shrink is bipolar** - 0% at the centre, because that is the no-op. Only the
  printed number changed; the values sent to the engine are identical. Edge Feather reads 74% at
  its default instead of 78%.
- **A V2 render no longer stalls when the screen goes off.** V2 had a best-effort notification
  only, and the activity owned the job. It now takes the same foreground service the Video tab
  uses and holds a partial wake lock for the duration, released on every exit path. Picked files
  also keep their read grant across a process loss - `takePersistableUriPermission` was never
  called anywhere in the app, so a render that lost the activity lost its inputs.
- **The gallery can be screenshotted.** FLAG_SECURE was set whenever the gallery was visible and
  unlocked, which also blanked the recent-apps thumbnail and made every screenshot fail. The vault
  PIN, the encryption and the locked screen are untouched - only the OS-level capture block is
  gone.
- **Turned-face forehead: verification, not a new fix.** Build 120 made an estimated (profile)
  pose force a real neural pass. If the forehead is still wrong the next suspect is the mask
  feather, not the tracking - check whether turned frames report "Profile Keyframe".

Not in this build, and not quietly dropped: the low-opacity look (still needs `target.png`), the
V2 accelerator choice, mouth restoration, optical flow in V2, and the app-wide performance panel.

## [1.1.0.39] - Build 120 — 2026-11-22 (Engine and Quality were the same panel, and a turned face tore itself apart)

Four things from your screenshots, all fixed.

- **You were right: Engine and Quality were literally the same panel.** `_qualitySection(engineOnly:
  true)` and `_qualitySection(engineOnly: false)` both returned the SAME `_engineCard()`, so Engine
  showed profiles + resolution + tracking + blend sliders, and Quality showed all of that again with
  the export card bolted underneath. It was copy-paste - one widget, drawn twice. Now Engine owns
  profiles, resolution, tracking and strict quality; Quality owns **Blend, Mask Expand &
  Anti-Mosaic** plus export. Nothing appears on both.
- **The face tearing on a head turn is fixed.** `ProfileLandmarkCompletion` invents the landmarks
  the detector cannot see, using your last good pose. Those estimated points are fine for placing a
  mask and wrong for warping a cached patch - it drags the old frontal nose and forehead onto
  positions the turned face is not at, which is exactly the smear you see. Estimated landmarks now
  force a real neural pass instead of a warp. Measured landmarks still reuse, so still frames cost
  nothing extra.
- **The buttons are no longer painted on top of each other.** On your finished-render screen the
  "Clip 14.5s" row had the Status tab sitting on top of it. That was not a z-order bug: the preview
  card had grown past its 36%-of-screen cap (video + transport + sync caption + chips + clip row)
  and its last row was drawing outside the box. The picture now absorbs the leftover height and the
  clip row drops itself when there is no room for it - "Change" also lives on the Engine panel, so
  nothing becomes unreachable.
- **Two tests were asserting the bugs.** One opened the Quality panel and looked for the engine
  card - it passed *because* of the copy-paste. Two others were tapping switches that had become
  on-by-default, so they turned them off and then asserted on. Both repaired, and new tests now
  pin the panel separation and the turned-face keyframe.

Still open, unchanged: the low-opacity look needs `target.png` from the blend dump before I touch
it - I am not guessing a third time.

## [1.1.0.38] - Build 119 — 2026-11-22 (One preview pane, and the live preview stopped squashing frames)

- **The crowded preview is gone.** During a render the Video tab drew a live *before* player on the
  left and, on the right, a picture the engine had already stitched as before | rendered. So the
  screen held two "befores" and each real picture was only a quarter of the screen wide. There is
  now **one** pane: left is the before, right is the frame being rendered, and the divider is drawn
  by the app instead of baked into the picture. Nothing is duplicated and nothing is shrunk twice.
- **The live preview was silently squashing every frame.** The preview writer sized its canvas as
  "240 wide, height = 240 x H / W, then clamped to 360". On your 720x1280 clip that computes 427,
  clamps to 360, and draws a 0.5625-aspect frame into a 0.667-aspect box - about 19% vertical
  squash, in the one view used to judge whether a face looks right. The size now fits inside the
  budget with the frame's true aspect ratio, so portrait, landscape and square all come out
  correct.
- **After a render you get the comparison playing, not a still.** The finished preview opens on
  **Side by side** and hands over to the same player the V2 tab uses, so both clips play and stay
  seeked together. The Before / After / Side by side chips still work, and choosing one rebuilds
  the player rather than leaving two players disagreeing about which view they are in. Side by
  side only appears once there is an output, because it needs two sources to mean anything.
- **Two tests that had been dead for two builds now run again.** They still looked for a label
  renamed some time ago ("Try fast face detection"), so they had been failing without anyone
  reading the result. They now check the label that exists, and assert that fast detection and the
  smaller detector input **start on** rather than tapping them off and then expecting on - which
  is what they had been doing since those defaults changed in build 116.
- **A test now guards the preview's pane count.** Build 118 shipped a completely blank Engine
  section that compiled, analyzed clean and passed every test. The same class of drift caused this
  preview problem. Tests now assert how many pictures the preview draws in each mode and how each
  one is fitted, because "it renders something" was never the property that broke.

## [1.1.0.37] - Build 118 — 2026-11-22 (The Engine tab was blank, and the Video preview now behaves like V2)

- **The Engine tab was drawing nothing at all.** Not "empty looking" — genuinely blank.
  `_engineCard()` returned an empty `Column` with a comment where the card used to be. My own
  split in build 114 moved the whole card into the other function and left this one behind. The
  pinned footer then took the remaining height, which is exactly what your screenshot shows. It
  now draws the real card: profiles, tracking, strict quality, then blend / mask expand /
  anti-mosaic.
- **The Video tab preview works like V2 now.** The always-on side-by-side is gone. On load, the
  clip plays on its own. During a render you get the live pair. When it finishes, you choose
  **Before / After / Side by side** from chips under the preview, same as V2. Making the left pane
  *play* in build 115 was me misreading the request: you wanted the split gone until there was
  something to compare against.
- **The V2 time breakdown was lying about where the time goes.** "model 11.0s" across 434 frames
  of 224x224 inference cannot be model time — it is dominated by per-call ONNX session overhead.
  The line now says so, and names detection, decode and pixel conversion as the honest levers
  instead of sending you at the model.
- **Still open, and this is the important one:** the low-opacity look. Comparing your two
  screenshots settles what it is not — a correct, full-opacity blend is running on the same phone
  on the Video tab, so this is not an alpha problem in the compositor and I should stop changing
  mask shapes for it. In V2 both panes, target included, carry a cyan cast and heavy glow, which
  means the damage is applied to the whole frame before or around the blend: colour matching,
  YUV conversion, or a protection multiply. The blend dump from build 117 answers which one in a
  single look — if `target.png` already has the cast it is decode; if it is clean, it is colour
  match or the blend multiply. Run the dump and I will fix the right one instead of guessing again.
## [1.1.0.36] - Build 117 — 2026-11-22 (A switch that saves pictures of what the mask is actually doing)

- **This build exists to answer one question with an image instead of a guess.** For roughly thirty
  builds the report has been "the source image shows through, like the top layer's opacity is low".
  Six different things were changed chasing it: mask taper, mask crop, colour matching, the eye
  band, and the saturated-mask rectangle. Some were real bugs. None was ever checked against a
  picture of what the mask actually covers.
- **The machinery was already there and never switched on.** `V2FrameDiagnostics` captures the
  aligned source, the raw model mask, the final alpha and both frames; `V2StillPipeline` already
  accepts a listener. **No caller had ever passed one.** So the ability to see the problem has
  existed the whole time, unused.
- **New: V2 → Status → "Save blend-dump images".** Off by default. Turn it on, run one render, and
  the first two frames also save:
  - `mask_hot.png` — the raw model mask, enlarged, white is swapped
  - `alpha_hot.png` — the final alpha after crop, taper and eye guard, red where it will blend
  - `masked_source.png` — the source face with that alpha over black
  - `target.png` / `composite.png` — before and after
  - `side_by_side.png` — the two halves together
- **Then press "Export dump images"** and they are copied to `Downloads/TurboSwapBlendDump`. No adb,
  no cable. Send them back and the question gets settled by looking at it.
- What it will tell us, either way: if the alpha is a rectangle, the peel is the mask shape and I
  stop touching colour. If the alpha is a clean face and the peel is still there, the mask is not
  the culprit and I have been fixing the wrong thing.
- Diagnostics never run on a normal render: the switch is off, the writer refuses to run
  concurrently, and a failed dump cannot fail the render. 5 new tests cover the writer.
## [1.1.0.35] - Build 116 — 2026-11-22 (The left pane plays your clip, and both tabs default to speed)

- **The frozen left pane is gone.** It was never a race or a stale frame: every pane in the
  side-by-side viewer was an `Image.file`, so the "Before" side was handed a still thumbnail and the
  "Rendering" side the last published JPEG. Both are photographs by construction — the pane could
  not move no matter what the engine did. The left pane is now an actual Android `VideoView`
  playing your clip, muted and looping from the trim start, so it moves while the render moves.
- **V2 detection defaults are on.** Measured at roughly 248 ms per detected frame, that was about
  110 seconds of a 190-second render on a 15 second clip. "Fast face detection" and "Smaller
  detector input" now start **on** instead of off. Output size and frame rate are untouched — those
  are not levers, by your instruction. Both switches stay adjustable, and the labels now say what
  each one actually does instead of calling them experimental.
- **Less garbage per frame on the Video tab.** The dual-face path allocated three fresh
  full-frame bitmaps every frame — about 11 MB, roughly 5 GB across a 453-frame clip. That is the
  garbage collector behind a "Min 30 ms / Max 7647 ms per frame" spread. One of the three is now
  reused and recycled with the frame. Nothing is downscaled, skipped or shortened.
- **Still to come, and I am not pretending otherwise:** a diagnostic dump of the mask and final
  alpha for a single frame, so the remaining blending question gets settled with a picture instead
  of another guess. This build is the preview, detection and memory work.
## [1.1.0.34] - Build 115 — 2026-11-22 (A translucent rectangle was being stamped over your face)

- **This build is a diagnostic test, not the finished fix-list.** One change only, so that if the
  face looks different you know exactly what changed. The left preview pane is *still* a frozen
  still in this build; the video player is not in yet.
- **What was wrong.** When the swapper returned a full mask, the compositor replaced the mask with
  the edge taper alone. The taper is a soft-edged **rectangle**: zero at the border, 0.78 at 14% in,
  never 1. On those frames the app blended a translucent rectangular patch of your source photo over
  the target — strongest in the centre, still ~78% opaque at the face edge.
- Measured, same crop and landmarks: the old alpha covered **98.2%** of the crop. The new face-shaped
  oval covers **51.3%**.
- **What it does now.** A saturated mask is shaped by an oval built from your landmarks, sized on
  inter-ocular distance (2.2 IOD wide, 2.9 tall). With no landmarks it falls back to a centred oval.
  Partial masks — which were already correct — are untouched, verified byte-identical to the
  previous implementation across all 16 option combinations.
- **Proven at the pixel level.** With a red target frame and a grey source: the four corners now come
  back exactly pure target, and the centre still blends. Source photo no longer reaches the corners.
- **Honest limit.** This only affects frames where the mask is saturated. I do not know what share of
  frames that is. If the translucent look persists, the next step is a diagnostic dump of the mask
  and final alpha for a single frame, rather than another guess.
- Tests: **73/73** in the fast native loop. A test that had been *pinioning this bug* (asserting the
  rectangle was preserved) was rewritten to assert the correct shape instead.

## [1.1.0.33] - Build 114 — 2026-11-22 (The eye band was erasing the whole face, and both tabs are sectioned again)

- **The eye-band switch was not making the render worse — it was deleting the face.** The mask it
  builds is a multiplier where 1 keeps a pixel and 0 drops it. The array behind it was zero-filled,
  and the code filling in the eye band deliberately skipped every row and column outside it to
  "leave the 1-filled default alone" — a default that was only ever set on the *disabled* path. So
  with the switch on, every pixel outside the brows-and-lashes band was multiplied by zero.
  Measured before: the guard consumed **100%** of the 224x224 face crop. After: **11.7%**, of which
  4.9% is fully dropped and the rest is the soft edge. It now defaults **off**.
- **The label was wrong too.** It said the guard was video-only and that a single-photo render had
  no eye band to hand back. The native side has always passed the switch into the photo render. The
  control is now offered on both paths and the sentence matches the code.
- **The live previews were frozen because the picture was announced before it existed.** Each
  side-by-side frame's path went into the preview list *before* its bytes were written; the UI
  rejected any path not yet on disk and fell back to the newest entry — the same unfinished file.
  Publish now happens only after a successful write, and the UI no longer discards mid-decode frames.
- **Both tabs are sectioned again.** Video: Engine, Quality, Faces, Trim, Status. V2: Render, Faces,
  Quality, Trim, Status. One preview pinned at the top, the primary action in a footer that never
  scrolls away, and **no swipe between sections** — the bar is tap-only, because the swipeable
  switcher is what you had me revert in 1.1.0.29c. Panels stay mounted, so switching never tears
  down a video player.
- **The trim scrub preview is gone from both tabs** — the 120 px frame, its "Frame at 00:00" label,
  the scrub slider and the single-frame steppers. The trim handles stay, because they decide what
  gets rendered. One line now says whether the whole clip or just the window will render.
- **Post-render text no longer lands on the video.** The summary and save confirmation were bare
  text with no background, drawn over the picture, which is why the play button underneath could not
  be pressed. They have their own opaque surface now.
- **Zoom is gone from the V2 live comparison.** It was only reachable through the Freeze button;
  both are removed.
- **Changelog gap closed.** 112 and 113 shipped with no entry, which is why About reported 1.1.0.29d
  as newest while the header said 1.1.0.32.
- **Tests:** 290 native (0 failed, 2 skipped, including four new eye-band tests where there were
  none), 113 Flutter, analyzer clean.

## [1.1.0.32] - Build 113 — 2026-11-22 (Colour matching is now corrected per cell, and in brightness instead of only contrast)

- The correction was only matching contrast, never brightness. The old rule computed one gain and
  nothing else, so a face that came out too dark stayed too dark. It now applies a gain **and** an
  offset per region, which moves the average brightness rather than just the spread around it.
- One correction for the whole face became sixteen. Statistics came from a single window in the
  middle of the face, so a face lit from one side was corrected correctly in the middle and wrongly
  at the jaw. The window is split 4x4, each cell is corrected from its own pixels, and the
  corrections are blended across boundaries so there is no visible grid.
- A patch with too few pixels borrows the whole-face correction. Inventing a value for it would
  leave an uncorrected patch beside corrected ones — a new seam replacing an old one.
- You can now see when the correction declined to run: skipped-for-coverage, skipped-for-samples,
  clamped cells and cells actually used are reported instead of silently doing nothing.
- Nothing changed in layout, tracking, or the way a render stops.
- Tests: 286 native (0 failed, 2 skipped), 113 Flutter, analyzer clean.

## [1.1.0.31] - Build 112 — 2026-11-22 (The tracking-hold work — note what is and is not confirmed in this build)

- This entry was written after the fact. Build 112 shipped with no changelog entry; this fills
  the gap rather than describing what you will notice.
- Built to contain: a lost face held for a fixed **duration** instead of a fixed frame count (the
  same clip held a lost face 0.27 s at 30 fps and 0.13 s at 60 fps, and nobody chose either
  number); a held frame projected along last known movement instead of frozen; sudden movement
  decaying toward the new position over half a step so the mask edge stops popping; and one
  failed frame no longer ending the render.
- **Caveat, on the record:** a source check of this tree on 2026-11-22 found the colour half of
  this work, but could **not** find the duration-based hold or the renamed per-frame counters.
  Either 112 does not carry all of the tracking work, or this tree is not the tree 112 was built
  from. Recorded as unknown rather than guessed.
- If your Status panel shows held-frame counts, that work is in. If it only shows the old
  counters, it is not.

## [1.1.0.29d] - Build 110d — 2026-11-22 (One thing: the double preview card on the Video tab)

## [1.1.0.29c] - Build 110c — 2026-11-22 (One thing: tabs stop swiping)

## [1.1.0.29b] - Build 110b — 2026-11-22 (One thing: the V2 eye/brow band)

## [1.1.0.29a] - Build 110a — 2026-11-22 (One thing: the revision marker)

## [1.1.0.29] - Build 110 — 2026-11-22 (Regressions from build 109, no new features)

## [1.1.0.28] - Build 109 — 2026-11-22 (Two tabs rebuilt, faces stop blinking, one build number)
