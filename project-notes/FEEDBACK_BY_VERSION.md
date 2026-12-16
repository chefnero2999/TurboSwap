# Owner feedback by version — brief

Compiled 2026-11-22, while build 114 is on the phone under test.
Sources: `project-notes/V2_*_PHONE_FEEDBACK.md`, `V2_CURRENT_WORK.md`,
`POST_V0201_USER_FIX_CHECKLIST.md`, `BUILD_LEDGER.md`, `CHANGELOG.md`, `AGENTS.md`,
`HANDOFF_STATE.md`, `VERSION_LOCK.md`.

**Where a version has no recorded verdict, this says so instead of inventing one.**
His feedback arrived mostly as short spoken-style verdicts, so they are quoted tight.

---

## The table

| Version | Build | Status from his side | The verdict he gave |
|---|---|---|---|
| 0.18.6+31 | 31 | tested | Output looks like a **peel-off face mask / badly blended**. **Mouth still not fixed.** |
| 0.18.7+32 | 32 | tested | Same clip again; frames nearly identical. 112.9 s vs 122.2 s before. No quality verdict stated. |
| 0.18.8+33 | 33 | tested | **"Mouth sometimes good and sometimes distorted; face sometimes renders well and sometimes looks like a facial mask."** Couldn't tell if faster. Face lock once lost **never returns**. |
| 0.18.9+34 | 34 | tested | Two matched-input runs, pasted full reports. **No visual-quality comment given yet.** |
| 0.20.1 | — | fix list issued | Long checklist: overflow strips, V2 thumbnails, Video Fast/Balanced/Quality, per-render selectors, remove Playback Speed + Audio Studio, audit V2 settings. |
| 1.1.0.1 | 82 | tested | **"Blending and mouth still not fixed. V2 noticeably faster."** |
| 1.1.0.27 | 107 | **GOOD — locked** | The only build he called good. Its layout is the reference. |
| 1.1.0.28 – .30g | 108–111g | **rejected** | Everything after .27 was rejected; those APKs and links were deleted on request. |
| 1.1.0.30a | 111a | installed, testing | He began listing what was missing or wrong; that list was to be the whole input for .30b. |
| 1.1.0.30g/h/i | 111 | tested | No verdict recorded in this tree. |
| 1.1.0.31 | 112 | tested | Shipped with **no changelog entry**; added after the fact. No verdict recorded. |
| 1.1.0.32 | 113 | installed | Shipped; superseded by 114 before a verdict was recorded. |
| 1.1.0.33 | 114 | **on the phone now** | Pending. Seven fixes; see `BUILD_LEDGER.md`. |

---

## The five things that keep coming back

These are the complaints that span multiple versions and are **still not confirmed fixed**.
Nothing below should be called fixed without him saying so on a device.

**1. Blending — the "peel-off mask" look. Oldest unresolved complaint.**
Stated at 0.18.6, again at 0.18.8, again at 1.1.0.1. Nine-plus versions later it has never been
confirmed fixed. Work done since: `V2MaskTaper` (14% smoothstep edge instead of 3 px blur), the
mask-crop sliders (his own workaround, made into a button), and per-cell colour matching in .32/113.
**He has not said any of it worked.**

**2. The mouth.** Teeth and lips distortion, double mouth, seam. His most precise phrasing is
*"sometimes good and sometimes distorted"* — which points at temporal instability, not a constant
bug. The recorded finding that matters: reference tools fix the mouth by **keeping more of the
target**, not by improving the swapped mouth.

**3. Speed.** His only positive speed statement is *"V2 noticeably faster"* at build 82, with no
controlled comparison behind it. Measured bottlenecks are face **detection** (~248 ms/frame,
50–64 s on short clips) and **blending** (34.3 s on a 10 s clip). Do not quote a speed-up without
identical clip, same phone, same settings.

**4. Face lock lost never comes back.** Confirmed in source: `V2FaceTracker` permanently locks after
8 consecutive missing/ambiguous frames. **This is a designed limitation, not a bug** — and after loss
the render keeps running detection on every frame for nothing. Fixing it needs identity-aware
reacquisition so it never silently switches person.

**5. Layout and wasted space.** A long run of complaints: duplicate/frozen previews, the trim-scrub
preview being *"too big… useless and space consuming"*, post-render text covering the preview and
blocking play, scroll-heavy tabs. All of these are what 114 addresses.

---

## Questions he asked that have answers

- **Why is multi-source capped at 4 photos?** An implementation/validation cap, not a model limit.
- **Why a size limit?** Combined *original* pixels capped at 12 MP for video (a 24 MiB encoded cap
  per image sits separately). Decoded at full resolution and held together, so it can reject even one
  12 MP+ photo. His two-source failure at 0.18.8 was never confirmed to be this.
- **Is the black player area a failure?** No — paused platform views and dark first frames don't
  appear in screenshots. He later confirmed preview playback was actually fine.

---

## Standing instructions he has repeated (these govern the work)

gofile.io banned forever · never pick an upload host without asking · APKs never stored in the
workspace · one live link, deleted and confirmed `404` once he has the file · one preview per tab,
nowhere else · zoom/pan must not exist · **.27 layout is the reference** · both tabs matter, **Video
is priority #1** · real RAM ~2.5–3 GB · zero `.onnx` · all fixes in **one** build, no split builds ·
build only on an explicit "go ahead", never in response to a question · don't call a fix fixed
without device evidence.

---

## Still on the list, not yet built

V2 saved-video thumbnails · per-render face swapper / occluder / restorer end-to-end validation ·
Video profile coverage review · V2 preview-vs-saved quality investigation · Studio small/distant
face detection · original-Video tracking and mouth · real foreground-service background rendering ·
automatic person/body/outfit selection (Dress Swapper — research only, nothing functional).

**Not started, and I should ask before touching it:** the "new tab of completely different stuffs"
he mentioned once.
