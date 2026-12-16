# Lab experiments — spec

Agreed 2026-11-22. Four experiments, in build order. Each is instrumentation: numbers and
images, never a render into the open clip.

Read `AGENTS.md` section 8 first. That contract governs all four.

**Status.**

| # | Tool | Code | Compiles | Unit tests | Run on a device |
|---|---|---|---|---|---|
| 1 | Preflight | written | yes (debug + Flutter release) | n/a | **no** |
| 2 | Drift | written | yes | 9 tests, all passing | **no** |
| 3 | ~~Split-Face A/B~~ | **scrapped by the owner** | — | — | — |
| 4 | Recreate | not started | — | — | — |

"Compiles" is the only thing verified here. Whether Preflight's verdict is *correct* and whether
Drift's diff is *useful* are unanswered until someone presses the buttons on a phone.

---

## Ground rules that apply to all four

- **No new pub dependencies.** The app has exactly two (`flutter`, `material_ui`). Every file
  operation goes through a MethodChannel to Kotlin. Lab tools follow that pattern — no
  `path_provider`, no `file_picker`, no `share_plus`.
- **Every card carries a literal subtitle** stating what comes out. The name is decoration;
  the subtitle is the contract. This exists because *Mask inspector* and *Identity blender*
  both promised outcomes they did not deliver.
- **Every result is copyable or saveable as a file.** A number on a screen that cannot leave
  the screen is not evidence.
- **Every tool reports what it actually did**, including "I could not read this file" and
  "this setting had no effect". A tool that cannot fail honestly is not an experiment.
- Tools are reachable at `lib/screens/lab_screen.dart`. Per-clip tools go behind the flask
  icon in `lib/widgets/lab_tools_sheet.dart`; clip-independent tools live in the Lab tab list.

---

## 1. Preflight  —  clip-independent

**Subtitle:** *"Reads the clip before a render and reports what will go wrong."*

### Why first
The expensive failure is not a wrong pixel. It is a twenty-minute render that drags or dies
because of something knowable in the first two seconds. Preflight converts a wasted afternoon
into a refused tap.

### Input
The clip already open in the Video tab (`VideoSwapEngine.currentVideo`), or a URI passed in.
One read. No decode of the full clip, no render.

### Output
A verdict line plus a table of facts:

| Field | Source |
|---|---|
| Codec, width × height, rotation | `VideoInspectInfo` (`VideoSwapEngine.kt:63`) |
| Duration, nominal fps, computed frame count | `durationMs`, `fps` |
| Audio track present | `hasAudio` |
| Target resolution vs. source | compare `VideoInspectInfo` with `defaultVideoResolution` |
| Estimated output frames | `(durationMs / 1000) * fps`, minus trim |
| Estimated output size | the existing bitrate formula at `VideoSwapEngine.kt:659` |
| Free storage on the output volume | `StatFs` on `filesDir` |
| Installed swapper / masker / restorer that will actually be used | `NeuralFaceEngine.effectiveModelId(settings, isVideo = true, kind = …)` — resolves `inherit` the same way the engine does |
| Thermal state | existing thermal guard read |
| Battery level | existing battery guard read |
| Verdict | see below |

**Verdict** is one of:
- **OK** — nothing known will stop it.
- **Warn** — will probably finish, with a named risk (e.g. estimated output 2.1 GB, 800 MB free).
- **Refuse** — a named fact means it will fail (e.g. no swapper installed; output volume too
  small for the estimate).

Each warn/refuse names its reason in the same line. No unexplained red.

### Honesty requirement
The size estimate is an estimate from a bitrate formula, not a measurement. It must be
labelled `estimated`, and Preflight must never present it as a guarantee. If any field cannot
be read, print `unknown` — never a default that looks like a reading.

### Resolved-vs-misconfigured
Preflight shows the **effective** model id, not the raw setting. `inherit` resolving to
`hififace` is the useful fact; `inherit` alone is not. This is the one place Preflight earns
its keep beyond metadata — it exposes a misconfigured per-mode override that the user forgot
they set.

### Risk: low
Read-only. Reuses `inspectVideoInternal` and existing settings reads. No V2 core, no render.

---

## 2. Drift  —  clip-independent

**Subtitle:** *"Shows what changed in your settings, and what your settings are not doing."*

### Why
Settings have been added, renamed, migrated and silently rewritten across 100 builds. Some
values no longer do what their names say. Examples already in the code: `powerProfile` is
"kept for backward prefs compat only"; `acceleratorMode` accepts `"auto"` as an alias for
`"xnnpack"`; a migration rewrites a saved `nnapi` to `auto`. A user looking at the settings
screen has no way to learn any of that.

### Two real behaviours (this is the honest version of "drift")

**(a) Changes since a snapshot.** Capture the settings to a file. Compare the current settings
against it later. Report added / removed / changed keys, with old and new values. This catches
what the user changed and forgot, *and* what the app changed without being asked.

**(b) Inert settings.** A static table of settings that are known to have no effect on the
current build path, each with a one-line reason. This is the more valuable half and it costs
nothing at runtime.

### The inert list, as verified in code today
- `powerProfile` — comment in `AppSettings.kt:26`: kept for backward prefs compat only.
- `acceleratorMode = "auto"` — alias for `"xnnpack"`, not a distinct mode.
- Node trace evidence: 740 of 740 nodes ran on CPU under every tier (recorded in the
  `nnapiFp16` comment). The accelerator tier therefore does nothing on that device today.
- `nnapi` — removed as a user-facing choice by migration; a saved value is rewritten.

**This list must be generated from what the code says, not from memory.** When it is built,
each entry needs the file and line it came from. An entry that is out of date is worse than no
entry, and it is the exact kind of stale claim this project has been burned by.

### Privacy requirement — non-negotiable
`AppSettings.kt` holds `vaultPinHash`. Drift's output is shareable, so:
- **`vaultPinHash` is never written to a Drift file.** Its presence is reported as
  `vaultPinSet: true/false`, nothing more.
- `devEmail` is not written either.
- Everything else is written in full, because it is all ordinary render configuration.

Redact by allowlist, not by blocklist: enumerate the keys that may be written. A new setting
added later then defaults to *not shared* rather than leaking by default.

### Output
A text file in `cacheDir/exports/`, same directory `AppLogger` already uses
(`cacheDir/exports/TurboSwap_BugReport_*.txt`), shared with the same intent machinery
`exportBugReport` already uses at `MainActivity.kt:1873`.

### Risk: low
Reads `SharedPreferences("turboswap_settings_v10")` and `AppSettings.load()`. Writes one text
file to cache. Nothing else.

---

## 3. Split-Face A/B  —  SCRAPPED

**Dropped by the owner on 2026-11-22, before any code was written.** Kept here so it is not
re-proposed by a future agent that has not read the decision, and so the reasoning below is
not lost if it is ever wanted back. No part of this is implemented.

The one finding worth keeping: `generate3UpSwapperGrid` hardcodes three swappers and falls back
to `geometric_3d`, so it was never usable for an arbitrary A/B. If this is ever rebuilt, it
still needs its own path.

### Original design (superseded)


**Subtitle:** *"Renders the same face with two models, left half one, right half the other.
Best on portraits, selfies and close-ups."*

### What it does
Two swappers run on the same target face from the same source. Model A's result is kept on the
left of the face, model B's on the right, with a hard vertical seam at the face centre. Both
models are labelled on the output.

### Why it is not `generate3UpSwapperGrid`
That existing function (`SwapController.kt:1117`) is **not reusable** for this. It hardcodes
`listOf("hififace", "hyperswap_1a", "simswap_256")`, caps at `.take(3)`, and falls back to a
geometric 3D panel. It ignores the installed set. Split-Face A/B gets its own path that
respects what is actually installed.

### The seam
- Vertical split at the **detected face centre**, from the 5 keypoints already available
  (`slot.kps5`), not at the image centre.
- Hard edge, 1 px, **no feather across the seam**. Feathering would hide exactly the
  difference the tool exists to show.
- The seam must be visually obvious as a seam. If it looks blended, the comparison is invalid.

### Model choice
- Default: the two highest-priority installed swappers.
- User can override each side from installed models only.
- **If fewer than two swappers are installed, the tool says so and does nothing.** It must not
  substitute `geometric_3d` or any placeholder to look complete. That fallback is what makes
  the existing grid misleading.

### The hint belongs in the UI
"Only good for portraits, selfies and close-up pics" goes in the card subtitle, permanently,
not in release notes. Half-face splitting is meaningless on a group shot, a profile shot, or a
face smaller than a few hundred pixels — and a user who tries it on a wide shot will conclude
the tool is broken.

### Output
One PNG, both halves labelled with the model name and the per-side render time in ms. Saved,
not rendered into the clip.

### Risk: low–medium
Two swap passes on one still frame. Reads `kps5`, calls `NeuralFaceEngine.runSwapPatch` and
`NativeEngine.nativeBlendNeuralPatchEx` per side. **No change to V2 core, no change to frame
ownership, no video path.**

---

## 4. Recreate  —  the big one, and it is already 60% built

**Subtitle:** *"Saves a render's exact settings to a file, and loads them back to reproduce
it."*

### The find that changes the scope
**Recipes already exist.** `AppSettings.studioRecipesJson` holds a JSON array, created from a
gallery photo's metadata ("save as preset" in `gallery_screen.dart:146`) and applied in
`studio_screen.dart:1456`. The stored shape is:

```
name, skinMatch, relight, feather, antiMosaic, restoreStrength,
identityBlend, maskExpand, gazePreserve, hdRestore, keepOcclusion,
gradePreset, gradeParams[24]
```

Recreate is therefore **not a new system.** It is three additions to Recipes:
1. **Export to a file** and **import from a file.**
2. **Widen the schema** to cover video: resolution, fps cap, bitrate, codec, keyframe, live
   preview, plus the model ids that actually ran (`effectiveModelId`, not `inherit`).
3. **Version the format**, so an old file still loads and a newer file fails with a message
   rather than loading half-configured.

**This is the first task: read the Recipes implementation and decide extend-vs-replace. Do not
build a second parallel format.** Two settings formats that drift apart is the same class of
bug as two signing keys.

### Schema
A single JSON object, human-readable and hand-editable:

```json
{
  "turboswap_recreate": 1,
  "name": "Night portrait, HiFiFace",
  "created": "2026-11-22T18:04:00Z",
  "app": { "versionName": "1.1.0.20", "versionCode": 100 },
  "kind": "photo" | "video",
  "models": { "swapper": "hififace", "masker": "xseg_1", "restorer": "gpen_512" },
  "settings": { "...": "only the keys that affect this render" },
  "clip": { "width": 1080, "height": 1920, "fps": 30, "durationMs": 10200 }
}
```

- `turboswap_recreate` is the format version. Bump only for a breaking change.
- `app` records what produced it. This is the field that makes a reproduction honest: if you
  load a recipe made on 100 into build 104, Recreate can say *"made on an older build"*
  instead of silently producing a different result.
- `clip` is context, not a constraint. A recipe can be applied to a different clip.
- **Never written:** `vaultPinHash`, `devEmail`, file paths, timestamps of the actual clip
  file. A recipe is settings, not personal data.

### Import behaviour
- **Show a diff before applying.** Old value → new value, per field, with "apply" or "cancel".
  Silent wholesale overwrite is what makes import feel like a hijack.
- Unknown keys are **ignored with a visible note**, not an error and not a silent drop.
- Missing keys keep the current value and are listed as "not in this file".
- A file with a higher `turboswap_recreate` version **refuses** with a clear message.
- Malformed JSON produces a readable error naming the line, not a stack trace.

### The half that makes it a feature, not a debug tool
After testing, the user-facing version is: **a result in the Gallery can emit its recipe**, and
someone else can load that file and reproduce the look on their own photo. That is the
"double factor" the owner described — the settings travel with the result.

**Honest limit:** a recipe reproduces *settings*, not *pixels*. A different face, a different
model version, or a different device will not give an identical image. Recreate must say so in
its own subtitle. Promising an identical render would be the same overreach as the two tools
this spec exists to fix.

### Risk: medium
Touches the Recipes path, which Studio and Gallery both read. Widening the schema risks
breaking saved recipes from earlier builds — so the first requirement is a migration test that
loads an existing recipe JSON and asserts it still applies.

---

## Build order

| Order | Tool | Risk | Why here |
|---|---|---|---|
| 1 | **Preflight** | Low | Pure read, highest everyday value |
| 2 | **Drift** | Low | Pure read, retires the "accelerator does nothing" mystery instead of leaving it as folklore |
| 3 | **Split-Face A/B** | Low–medium | Needs one new render path but no V2 changes |
| 4 | **Recreate** | Medium | Touches shared Recipes state; needs the migration test |

Ship 1 and 2 together. They share no code with 3 and 4 and cannot destabilise them.

---

## What was verified, and what was assumed

Verified by reading the code in this repo:

- `VideoInspectInfo` exists with codec-adjacent fields (`width, height, rotation, durationMs,
  fps, hasAudio, thumbPath`) at `VideoSwapEngine.kt:63`. It does **not** expose codec mime —
  `V2VideoInfo` does (`V2VideoDecoder.kt:16`). Preflight will need the latter for a codec
  string, or must report codec as `unknown`.
- `NeuralFaceEngine.effectiveModelId` resolves `inherit` per mode, at `NeuralFaceEngine.kt:1314`.
- `generate3UpSwapperGrid` hardcodes three swappers and caps at three, at `SwapController.kt:1117`.
- Recipes exist in `studioRecipesJson`, written by `gallery_screen.dart:146` and read by
  `studio_screen.dart:1448`.
- `createBugReportFile` already writes version, device, SoC, execution mode, a settings subset,
  models and logs (`AppLogger.kt:72`), to `cacheDir/exports/`.
- `vaultPinHash` is in `AppSettingsData` (`AppSettings.kt:82`).
- No pub dependencies beyond `flutter` and `material_ui`.

**Assumed, not verified — check before building:**

- That `inspectVideoInternal` is cheap enough to call on tap for a large clip. It may open a
  decoder; it may not. Measure before claiming Preflight is instant.
- That `kps5` is non-null for arbitrary target stills. Split-Face A/B must handle null and
  say the face was not found rather than crashing.
- That the estimator at `VideoSwapEngine.kt:659` is accurate enough for a warn/refuse verdict.
  If it is off by 2×, a "refuse" will be wrong and users will be angry. Calibrate against one
  real render before shipping the verdict, or ship **Warn only** and no **Refuse** until it has
  been checked.
