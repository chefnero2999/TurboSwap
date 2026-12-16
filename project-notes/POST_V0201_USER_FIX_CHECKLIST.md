# Post-v0.20.1 user requests and work status

Do not assemble, package, sign, upload or deliver a new APK until the requested fixes have been implemented and checked. Test compilation is permitted and is not APK packaging. Keep changes phased; preserve original audio, existing source models, user files and signing key. No unverified device or visual-quality claims.

## Requested work
- [ ] Fix overflow strips across the app; Models Hub policy-chip row and narrow bundle heading fixed in source, narrow regression passes, other layouts not yet audited.
- [ ] V2 saved video thumbnails like original Video in App Gallery, including safe recovery for existing V2 clips. New-save best-effort thumbnail and existing V2 backfill implemented in source; Android instrumentation tests compiled only, no device validation. Backfill runs when gallery is listed on IO, strictly retains raw JSON entries and uses AtomicFile, can delay loading on large galleries.
- [ ] Video tab Fast/Balanced/Quality profiles in that order, Fast selected by default, descriptions, automatically show Custom after manual changes. Initial source implementation sets patch reuse limits to 3/2/1, disables optical flow and mask reuse; manual engine controls and recipe restore select Custom. Widget regression passes; still review coverage of all manual controls and assess real-device quality/performance.
- [ ] Video tab per-render face swapper, occlusion masker and face restorer selectors: initial source implementation added with descriptions, installed-state, and explicit-choice availability guard; Flutter widget test passed, JVM compilation/test passed. Still needs direct end-to-end per-render dispatch/validation tests and Android device verification.
- [ ] Remove Video tab Playback Speed & Ramp and Audio Studio while keeping normal original audio; guard legacy recipes from re-enabling effects. Source edits begun, no real-device audio test.
- [ ] Audit V2 settings; remove or move truly redundant/no-op controls only after verifying effects.
- [ ] Improve V2 features thoughtfully based on user needs; specific further feature list to be clarified rather than guessed.
- [ ] Investigate V2 apparent loss of quality between preview and saved video: compare same timestamps/frames and encoder output, avoid unproven claims. Preview is downsized, sampled, pre-encode; output is full continuous H.264. May require a device and sample.
- [ ] Investigate Studio small/distant-face detection and rescue dependency. UI no longer automatically forces 3-point rescue; experimental target-only overlapping crop retry added when whole-image detection finds no face. Still requires real photos/device testing; no proof of improved recognition or correctness. Preserve face selection; never fabricate alignment or silently swap wrong person. Device/sample may be needed.
- [ ] Investigate original Video tracking/quality and mouth issues (teeth/lips distortion, double mouth or seam, flicker) and V2 missing-face segments; do not label fixed without evidence.
- [ ] Investigate V2 performance and compatible additional models/engine optimizations while retaining quality; benchmark and test before shipping, and observe unresolved model rights. No assumed quality/speed guarantees.
- [ ] Dress Swapper is a major early-stage project the user says was overlooked. Existing notes record offline outfit editing as research only: no functional try-on generator, segmentation, body selection or video outfit swap integrated. User wants explicit/unrestricted capabilities; do not promise unrestricted or nonconsensual intimate imagery. Confirm photo/video scope, consent and exact outfit transformation and validate model rights/Android compatibility before proposing implementation.
- [ ] Comprehensive tests, verify limitations and prepare changelog before building the APK at the end.

## Safeguards and facts
- Original Video and V2 are distinct engines. Don't conflate settings or alter the V2 model package without compatibility validation.
- Keep original audio; do not imply muxing or synchronization verified on device.
- Existing V2 gallery save deliberately avoids destructive eviction and handles corrupt indexes strictly. Thumbnail failure must not block or delete video; backfill must not prune or overwrite index.
- 3-point rescue is a fallback, not a cause of failed detection; making it optional doesn't fix recognition.
- Source progress and prior details: V2_REVIEW_IMPLEMENTATION_AND_CLEANUP.md, including the original release SHA and test logs.

## Twenty ideas user approved — implementation backlog

Menu:
1. Selected-tab highlight — source implemented.
2. Icons and descriptions — source implemented.
5. Render-in-progress indicators — source implemented for original Video/V2 via lightweight local status while drawer open; actual device behavior unverified.
6. Settings easy to access — source implemented.
7. Optional tab reorder — source implemented with up/down controls, preference saved separately; default order unchanged, bottom navigation unaffected.
8. Compact/comfortable spacing — source implemented and persisted.
9. Scrollable drawer — source implemented.
10. Close on selection or Back; no edge swipe — source implemented. Drawer mode disables PageView tab swiping; bottom-bar mode retains prior behavior. Settings choice saved, default bottom bar. Current PageView stays keyed to preserve state when toggling, real-device lifecycle not yet tested.

Other:
1. V2 person selector and robust tracking — pending, do not equate geometry-only auto lock with identity.
2. Tracking uncertainty/loss warnings — pending, some existing reports available.
3. Mouth-focused same-moment comparison — pending.
4. Short test render — original Video already exposes snippet, V2 needs design/implementation.
5. Render summary — existing V2 report provides coverage/timings; audit and improve, not mark complete yet.
6. Partial-save/stop/retry controls — existing V2 controls; inspect limitations and improve.
7. Model descriptions — initial original Video per-render selectors added; verify real model choices and device use.
9. Storage overview — audit existing Models Hub and Gallery displays and improve without auto-delete.
10. Private diagnostics — existing V2 private report excludes media paths; audit safe export of needed information.

## Continued work after user correctly objected to stopping early
- V2 short test clip implemented in source: UI requests first ~5 seconds; decoder stops before the first frame at/after the limit relative to the first decoded timestamp (minimum two frames), uses existing encoder finalization/audio-remux and private Gallery save, with explicit test-clip report if cutoff reached. Full shorter videos finish normally; manual stop remains a partial. Real codec, audio sync and behavior on a phone remain unverified. Existing temp output is replaced when a new render starts, but already saved Gallery results remain separate.
- Matched live thumbnail comparison can freeze and pinch/pan both sides together; useful for checking a mouth area but low-resolution, sampled, pre-encode, not a final-output/frame-accurate inspector. Reworked live panel for 320px screens after finding/fixing overflow in test.
- Added warning for unchanged frames and corrected tracking-loss text to distinguish optional geometry-only reacquisition; this does not fix missed faces or prove tracking identity.
- Added Models Hub storage overview: private Gallery directory and direct original/V2 model folder file byte totals, including trash/temporary direct files, excluding other storage/phone Gallery. Read-only, refreshable, no deletion.
- Found and removed V2-as-a-whole experimental wording in settings; individual genuinely experimental options remain marked.
- Automated checks: Flutter analyzer clean, all 32 Flutter tests pass; Android JVM suite passed and Android instrumentation compiled, not executed on phone. Logs `v2-testclip-compare-storage-full.log`, `v2-testclip-compare-storage-android-sequential.log`. Parallel tests initially created memory pressure; one Android run was stopped and rerun sequentially. No APK.

## Interim APK explicitly requested by user
TempFile `[link removed — file deleted from the host]/` ID `uJ1C7S1cnuc`, requested expiry 48 hours. Size 88,851,144 bytes; streamed host download SHA-256 `e32701cd3386f4e661623bbf0fbdae170e7b190f4e2d4f7cdd838fd814e85e1e` matched built package. Both generated APK copies removed from workspace after host verification; source and signing key preserved. Link is accessible to anyone who has it. If user requests deletion, use DELETE /api/file/uJ1C7S1cnuc and confirm download unavailable.

## User phone screenshots and requested menu revision
- User confirmed v0.20.2 download and requested deleting that TempFile upload plus every screenshot supplied so far, and future screenshots after reading. TempFile `uJ1C7S1cnuc` deletion returned success and the download endpoint returned HTTP 410. Removed all ten screenshot-named files in `uploads/`; no screenshot-named files remained in workspace outside ignored build/cache. Future incoming screenshots must be read then removed promptly; don't claim deletion from provider backups/other copies. Existing releases and signing key preserved.
- User clarified menu button stays where it was. Move Navigation settings lower in Settings; side menu is default when no saved preference exists while explicit existing user preference is preserved. Compact menu is always used and its Settings switch removed. User revised prior no-swipe instruction: left-to-right swipe from the left edge can begin in either screen half. Flutter drawer edge drag enabled, 32 logical-pixel edge zone; button still works and Back closes the open drawer. Android system Back may intercept edge gestures depending on device/navigation; no system-gesture exclusion was added and reliable behavior across full edge cannot be guaranteed without on-device testing.

## Latest source: Models Hub overflow
Replaced the problematic Wi-Fi/Strict Offline chip row with vertically stacked compact switches. A 320px Flutter widget test with 1.25 text scaling and the setting callback passes; full Flutter suite passes. Real phone validation and a new APK remain pending. This supersedes the earlier unresolved-status note but is not a claim of device validation.
