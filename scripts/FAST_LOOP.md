# The fast loop: testing without Gradle or Flutter

## The problem this solves

The full chain is `:app:testDebugUnitTest`, which requires:

1. `flutter build bundle --debug` (the Flutter frontend server: ~750 MB)
2. a Gradle daemon (~900 MB)
3. a Kotlin compiler daemon (~512 MB)

That is three JVMs and roughly 2.5 GB of process memory on a box with **1.9 GB and no swap**. The
result is OOM kills (`Gradle build daemon disappeared unexpectedly`), swap thrash that pushes load
average past 15 and makes even `ls` take 80 seconds, and multi-minute waits for what is usually a
one-line change. Plus a 4-minute toolchain restore whenever `/var/tmp` is wiped, because the JDK
lives there and there is no system `javac`.

## The fast loop

    scripts/fast_native_tests.sh              # everything it can reach
    scripts/fast_native_tests.sh V2FaceOval   # one class

Measured: **~20 s** to **~2 m 12 s**, 73 tests, no Gradle, no Flutter, no network, no toolchain
restore. It uses the system JDK 11 if JDK 21 is absent, and finds the Kotlin compiler jars in the
Gradle cache, running it **in one JVM** rather than spawning a daemon.

## What it covers, and what it honestly does not

**Covers** production classes with no `android.*` / `ai.onnxruntime.*` / `kotlinx.coroutines.*`
imports — the whole compositing and mask core: `V2Composite`, `V2MaskTaper`, `V2FaceOvalMask`,
`V2MaskCrop`, `V2EyeBandMask`, `V2ColorMatch`, geometry, source fusion, and their references.

**Does not cover** anything touching Android or ONNX Runtime (`V2StillPipeline`, `V2TensorRuntime`,
`V2VideoJob`), and **no Flutter tests at all**. Those still need the real gate:

    flutter analyze && flutter test
    gradlew :app:testDebugUnitTest

So: fast loop for the inner edit-compile-test cycle, full gate before any build. The fast loop is not
a substitute for the gate, and a green fast loop does not mean a green gate.

## Rules learned the hard way

- **Never trust the claim that a reference test proves production.** Three of these references
  contained the *bug* (`allMask` -> taper rectangle) and were asserting it stayed. A reference is
  only useful if you know which behaviour it froze and why.
- **A shared `Random` stream across an assertion is a trap.** Adding or removing a mask from a test
  loop silently changed the fixtures and made both sides compare different images. Draw fixtures
  once, up front.
- **A Kotlin warning can be mistaken for "no classes found".** Compiler output goes to
  `build/fast-tests/kotlin-compile.log`; the run list is built from `.class` files only.
- **If a script can pass while doing nothing, it will.** `check_changelog.sh` had exactly that
  failure. The guard here exits non-zero when no test classes are produced.
