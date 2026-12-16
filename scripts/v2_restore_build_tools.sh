#!/usr/bin/env bash
# Restore regenerable build tools outside the persisted workspace after a sandbox reset.
# No APKs, user media, existing models, signing key, or source files are modified.
set -euo pipefail
ROOT=/var/tmp/turboswap-tools
mkdir -p "$ROOT" /var/tmp/turboswap-gradle
cat > /var/tmp/turboswap-gradle/gradle.properties <<'PROPS'
org.gradle.jvmargs=-Xmx448m -XX:MaxMetaspaceSize=384m -XX:ReservedCodeCacheSize=128m -XX:+UseSerialGC -Dfile.encoding=UTF-8
org.gradle.daemon=false
org.gradle.parallel=false
org.gradle.workers.max=1
kotlin.compiler.execution.strategy=in-process
PROPS
if [ ! -x "$ROOT/flutter/bin/flutter" ]; then
  echo 'Downloading Flutter 3.50.1'
  curl -fL --retry 3 --silent --show-error https://storage.googleapis.com/flutter_infra_release/releases/stable/linux/flutter_linux_3.50.1-stable.tar.xz -o /var/tmp/turboswap-flutter-restore.tar.xz
  echo '4ad17fc8462fbcef2ba19ff4a78c0a16b7147fde1add8578e267ea62cdb92678  /var/tmp/turboswap-flutter-restore.tar.xz' | sha256sum -c -
  tar -xJf /var/tmp/turboswap-flutter-restore.tar.xz -C "$ROOT"
  rm /var/tmp/turboswap-flutter-restore.tar.xz
fi
if [ ! -x "$ROOT/jdk21/bin/java" ]; then
  echo 'Downloading Adoptium JDK 21'
  curl -fL --retry 3 --silent --show-error 'https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse' -o /var/tmp/turboswap-jdk-restore.tar.gz
  mkdir -p "$ROOT/jdk21"
  tar -xzf /var/tmp/turboswap-jdk-restore.tar.gz -C "$ROOT/jdk21" --strip-components=1
  rm /var/tmp/turboswap-jdk-restore.tar.gz
fi
if [ ! -x "$ROOT/android-sdk/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo 'Downloading Android command line tools'
  curl -fL --retry 3 --silent --show-error https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip -o /var/tmp/turboswap-android-tools-restore.zip
  mkdir -p "$ROOT/android-sdk/cmdline-tools"
  unzip -q /var/tmp/turboswap-android-tools-restore.zip -d "$ROOT/android-sdk/cmdline-tools"
  mv "$ROOT/android-sdk/cmdline-tools/cmdline-tools" "$ROOT/android-sdk/cmdline-tools/latest"
  rm /var/tmp/turboswap-android-tools-restore.zip
fi
export JAVA_HOME="$ROOT/jdk21" ANDROID_SDK_ROOT="$ROOT/android-sdk"
export PATH="$JAVA_HOME/bin:$PATH"
yes | "$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" --licenses >/var/tmp/turboswap-android-licenses.log || true
"$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" 'platforms;android-37.0' 'build-tools;37.0.0' 'platform-tools' 'ndk;28.2.13676358' 'cmake;3.22.1' > /var/tmp/turboswap-android-sdk-install.log

# --- Warm Gradle's plugin/dependency cache ---------------------------------------------
# Restoring Flutter but not Gradle's cache was the gap that made every job look broken:
# `./gradlew --offline` then failed with
#     Plugin [id: 'org.gradle.kotlin.kotlin-dsl', version: '6.4.2'] was not found
# which reads like a broken project and is really an empty cache. Warming it here costs one
# network fetch after a reset and makes every later compile work offline.
#
# Skipped when the cache already looks populated, so a normal turn pays nothing.
export GRADLE_USER_HOME=/var/tmp/turboswap-gradle
if [ -d "/home/user/android" ] && [ -x "/home/user/android/gradlew" ]; then
  if [ ! -d "$GRADLE_USER_HOME/caches/modules-2/files-2.1" ]; then
    echo 'Warming Gradle plugin cache (first run after a reset; a few minutes)'
    (
      cd /home/user/android
      chmod +x gradlew
      # A no-op task is enough: configuration alone resolves every plugin the project needs.
      ./gradlew help --console=plain >>/var/tmp/turboswap-gradle-warm.log 2>&1 \
        || echo '  warn: Gradle warm-up failed; compiles will need the network (see /var/tmp/turboswap-gradle-warm.log)'
    )
  else
    echo 'Gradle cache already warm'
  fi
fi
echo 'External build tools ready. Source scripts/v2_build_environment.sh and run flutter pub get before checks.'
