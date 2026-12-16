# What actually got fixed, and what my last answer was really about

You asked "do I propose replacing Gradle?" The honest answer is **no — and I should not have made
that the headline.** Here is the separation, because it matters.

## The 2–3 hour problem is SOLVED. Not by hand-building APKs.

The 2–3 hours was never one slow compile. It was:

1. **A 4-minute toolchain restore** every time `/var/tmp` was wiped (JDK + Flutter + Android SDK).
2. **OOM-killed builds** — three JVMs in a 1.9 GB box, no swap. `Gradle build daemon disappeared
   unexpectedly` was a kernel OOM kill, not a compiler bug.
3. **Swap thrash** pushing load average to 17, which made even `ls` take 80 seconds.
4. **A 4-minute Gradle round-trip to answer a 2-second question** ("did this mask change break
   anything?"), repeated dozens of times.
5. **A wrong diagnosis loop** — I kept treating a memory problem as a compiler problem.

Fixed by, in order of impact:

| fix | effect |
|---|---|
| `$GRADLE_USER_HOME/gradle.properties` was pinning `-Xmx512m` and **overriding** the project file | builds stopped being OOM-killed |
| `scripts/build_114_one_shot.sh` — sweep stale Flutter processes, bundle, sweep, assemble | one command, **2 m 56 s** |
| `scripts/fast_native_tests.sh` — javac + Kotlin in one JVM, no Gradle, no Flutter | **20 s – 2 m** for 73 tests |
| JUnit committed to `tools/lib/` | no dependency on the cache surviving |
| `dmesg` before guessing | stops the wrong-diagnosis loop |

**Result: build 114 went from "2 hours, failed twice" to "14 minutes, done."** That is the win, and
it is already banked. Nothing about it depends on hand-built APKs.

## What the hand-built APK actually was

A **demonstration**, not a proposal. You said "I've never heard of this," so I showed you the eight
tools underneath — proof of how the stack works, in one minute, with a real signed 8.6 KB APK.

That is teaching. It is not a plan for TurboSwap, and I muddied it by then listing risks as if I had
proposed it.

## What I actually propose

**Keep Gradle. Use it once per build instead of once per question.**

- Fast loop (`fast_native_tests.sh`) for the edit/test cycle — this is where the hours went.
- Gradle only when a real APK is needed, with the one-shot script.
- Never hand-build a release APK for your phone. The C++ (`hybrid_swap_jni`, 14 files, 276 KB) is
  exactly the part where a hand-built APK can *succeed quietly and be wrong* — shipping last month's
  swap engine with no error at all.

**The distinction that matters:** a manual build is allowed to fail loudly. It is not allowed to
succeed quietly and be wrong. That rule came from the empty-changelog APK, which shipped behind a
perfectly passing hash check.

## So, plainly

- Are we free of the 2–3 hour compiles? **Yes. Already.** 2 m 56 s, and 20 seconds for tests.
- Do we need hand-built APKs for that? **No.**
- Was the demo useful? **As an explanation, yes. As a plan, no.**
- Is there anything still slow? **Only the Flutter AOT step** (~1–2 min, unavoidable, it is the app
  itself being compiled to machine code). Gradle is not what makes that slow.

Nothing is broken. Nothing went backwards. My last message just buried the good news under a list of
risks for a plan I wasn't recommending.
