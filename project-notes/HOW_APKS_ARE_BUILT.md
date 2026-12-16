# How an APK is actually built (and why Gradle is optional)

You asked how this is possible after years of Android Studio. The answer: **Android Studio and
Gradle don't make APKs. Four command-line tools do.** Gradle is the butler that carries the tray.

---

## The proof, from this session

A working APK with one Activity, built in eight commands, in about a minute:

| step | tool | what it does | output |
|---|---|---|---|
| 1 | `aapt2 compile` | resources -> compiled `.flat` | `res.zip` 366 B |
| 2 | `aapt2 link` | resources + manifest -> binary XML + `resources.arsc`, generates `R.java` | `base.apk` 1,435 B |
| 3 | `javac` | Java -> `.class`, against `android.jar` | 3 classes |
| 4 | `d8` | `.class` -> **Dalvik bytecode** | `classes.dex` 1,744 B |
| 5 | `zip` | an APK *is* a zip; add the dex | 4,016 B |
| 6 | `zipalign` | 4-byte align uncompressed entries | verified |
| 7 | `apksigner` | v1+v2+v3 signatures | signed |
| 8 | `apksigner verify` | **cert `6beb0829…`** | 8,619 B installable |

That is the entire "build" of a trivial Android app. No Gradle file existed anywhere.

---

## What each tool really is

**`aapt2` (Android Asset Packaging Tool 2)** — the one that surprises people. It does not merely zip
your res folder. It **compiles** XML into Android's binary XML format (that's why
`AndroidManifest.xml` inside an APK looks like garbage in a text editor), builds `resources.arsc`
(a lookup table so `R.string.app_name` resolves to a real value at runtime), and generates the `R`
class **as Java source** that you then compile. This is also why resource IDs change between builds
and why "resource not found" crashes happen when libraries are mismatched.

**`javac`** — ordinary Java compiler. The only Android-specific thing is that `android.jar` is on the
classpath. Important: `android.jar` contains **stub methods that throw at runtime**. It exists to
compile against, not to run. All real behaviour is in the device's `framework.jar`.

**`d8`** — the step Android Studio hides from you. Android does not run Java bytecode; it runs
**DEX**, a register-based format designed for small devices. `d8` translates `.class` -> `.dex`.
(`r8` is `d8` plus shrinking, obfuscation and optimisation. `d8` alone is what you use when you
don't want your code renamed.)

**`zipalign`** — all uncompressed entries must start at 4-byte boundaries so the OS can memory-map
them instead of copying. Misaligned APKs can be rejected or warn.

**`apksigner`** — signs. Not optional: Android refuses to install an unsigned APK. Signature
schemes stack:
- **v1** — JAR signing, works everywhere, slow, signs each file
- **v2** — signs the whole APK as one blob, faster, tamper-evident at the archive level
- **v3** — adds key rotation support
- **v4** — a sidecar file for incremental install (`adb install --incremental`)

A `debug.keystore` is just an RSA key in a PKCS12 container. Which is why one cert
(`6beb0829…`) has signed every TurboSwap build: it's the same key file.

---

## So what is Gradle actually for?

Honestly: **dependency management, task ordering, and caching.** That's it. It:

1. resolves and downloads dependencies (your ONNX Runtime, AndroidX, Flutter engine),
2. figures out what order the tools run in, and which outputs are stale,
3. runs `aapt2`/`javac`/`d8`/`zipalign`/`apksigner` for you,
4. merges resources and manifests from many libraries (this is genuinely fiddly),
5. runs `r8`/`proguard` shrinking,
6. handles variants (debug/release/ABI splits/flavours).

You can do all of that by hand. People did, for years, with Ant and then without even that. Gradle
is a convenience that became a mandatory-feeling ritual.

The reason **nobody hand-builds a real app** is items 4 and 5, plus the native builds.

---

## What would actually be hard for *TurboSwap* specifically

Be clear-eyed. My demo proves the pipeline. It does **not** prove TurboSwap can skip Gradle cheaply.
The real obstacles, ranked:

**1. The Flutter half (the big one).**
Release Flutter isn't compiled to Java at all. It's:
- `.dart` -> `libapp.so` via Flutter's own AOT compiler (`gen_snapshot`), per ABI
- plus `flutter_assets/` (fonts, AssetManifest, your `changelog.json`)
- plus the `libflutter.so` engine

Gradle's Flutter plugin orchestrates `flutter build bundle` and then just packages the result. **So
the expensive part (AOT) happens outside Gradle either way** — meaning skipping Gradle does *not*
skip the 750 MB frontend server. That was never Gradle's fault.

**2. Native code.**
ONNX Runtime and your NEON kernels are `.so` files. If they're **prebuilt**, packaging them is just
putting them in `lib/arm64-v8a/` — easy. If anything is built from C/C++ source via CMake/NDK,
Gradle drives the NDK build. Reproducing that by hand means invoking `cmake` + `ninja` yourself.
*Needs checking before promising anything.*

**3. R8 shrinking.**
TurboSwap currently disables full-mode R8, so its output is close to "compile and dex". That helps.
But library resource merging (`androidx.*`, ONNX, Flutter engine) is the genuinely tedious part — it
means running `aapt2 link` with dozens of `-R` inputs and a merged manifest.

**4. Merged manifest.**
Android Studio merges `AndroidManifest.xml` from you plus every AAR. Permissions, providers,
activities. Getting this wrong produces install-time or runtime failures that are hard to read.

**Honest verdict:** the *pipeline* is understood and reproducible. A manual build of the **Java/Kotlin
side** is realistic and would remove the 900 MB Gradle daemon. A manual build of the **whole Flutter
app including AAR resource merging** is a real project with a real chance of subtle breakage, and I
would not promise it works until I've done it and installed the result.

---

## Practical middle ground (what I'd actually do)

Rather than replacing Gradle, **collar it**:

- `--no-daemon --max-workers=1` — one JVM instead of three (already in `gradle.properties`)
- run `flutter build bundle` once, then re-run only `:app:assembleRelease` — Gradle then skips the
  Flutter tasks entirely, which is most of the cost
- keep `$GRADLE_USER_HOME/gradle.properties` under version control, because it **silently overrides**
  the project's `gradle.properties` (this exact thing caused three OOM-killed builds)
- use `scripts/fast_native_tests.sh` for the edit/test loop so Gradle is only touched once per build

And if we ever do go fully manual, the sane order is: prove it on the **Java/Kotlin layer first**
(compile the swap engine's classes, dex, package the existing `libflutter.so` + `libapp.so` +
assets, sign, install). If that installs and runs, the rest is resource merging.

---

## The one-line version

An APK is a zip containing binary XML, a resource table, a DEX of your code, native `.so` libraries
and assets — signed, aligned. Gradle is a build scheduler for those tools, not a requirement. What
Gradle genuinely buys you is dependency resolution, library resource merging and shrinker wiring;
skip those and hand-building a real app gets painful fast, but it is never impossible.
