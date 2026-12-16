#!/usr/bin/env bash
# Source this before Flutter/Gradle work. Caches are regenerable and must not
# consume the shared workspace's persisted 128 MB / 10,000-file snapshot budget.
# SDK/tool locations under /var/tmp are ephemeral and may need restoration.
export PUB_CACHE=/var/tmp/turboswap-pub-cache-v0189
export GRADLE_USER_HOME=/var/tmp/turboswap-gradle
export ANDROID_SDK_ROOT=/var/tmp/turboswap-tools/android-sdk
export JAVA_HOME=/var/tmp/turboswap-tools/jdk21
export PATH=/var/tmp/turboswap-tools/flutter/bin:"$JAVA_HOME/bin":"$PATH"
export JAVA_TOOL_OPTIONS='-XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2'
# After a new sandbox or moving PUB_CACHE, run `flutter pub get` before testing.
# Avoid concurrent Flutter and Gradle builds; use one worker and in-process Kotlin.
# Invoke Gradle with --project-cache-dir /var/tmp/turboswap-android-project-gradle-cache
# so android/.gradle does not consume the workspace snapshot budget.
