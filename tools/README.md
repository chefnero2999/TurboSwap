# tools/

`lib/` holds **JUnit 4.13.2 + Hamcrest 1.3** (424 KB), committed on purpose.

Why they live here instead of being pulled from the Gradle cache: the cache is under `/var/tmp`,
which is wiped between turns. When it went, `scripts/fast_native_tests.sh` could not run, and the
only way back was `scripts/v2_restore_build_tools.sh` — a ~4 minute download of Flutter (2.6 GB),
the Android SDK (2.7 GB) and a JDK, followed by a cold Gradle warm-up. For running a test that
takes 20 seconds, that is absurd.

Note `.gitignore` has `*.jar`. These two are an explicit exception; if they ever disappear, re-copy
them from `$GRADLE_USER_HOME/caches`, or re-download from Maven Central:

    junit/junit/4.13.2
    org/hamcrest/hamcrest-core/1.3
