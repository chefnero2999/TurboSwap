import java.util.Properties

plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
    id("org.jetbrains.kotlin.android")
}

val versionPropsFile = rootProject.file("../version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) {
        versionPropsFile.inputStream().use { load(it) }
    }
}
val vMajor = versionProps.getProperty("MAJOR", "0").toInt()
val vMinor = versionProps.getProperty("MINOR", "9").toInt()
val vPatch = versionProps.getProperty("PATCH", "0").toInt()
// versionCode and the build number are the same number now.
//
// They were split at build 100, on the reasoning that a frozen versionCode was what let an
// update install over the previous build without an uninstall that would wipe downloaded
// models. That reasoning was wrong. An in-place update needs the same signature, the same
// applicationId, and a versionCode that is not LOWER than the installed one - 101 installs
// over 100 exactly as well as 100 installs over 100. The only thing the freeze actually did
// was make Android's own installer ordering disagree with the release number, so About had
// to explain two numbers and then printed the wrong one.
//
// What genuinely costs a user their models is an uninstall, and an uninstall is forced by a
// signature change, not by this integer. That is guarded by never losing the keystore.
val vBuild = versionProps.getProperty("BUILD", "12").toInt()
// Four-part name. HOTFIX is the last digit that goes up on every new version:
// 1.1.0 -> 1.1.0.1 -> 1.1.0.2. Older files without HOTFIX keep working.
val vHotfix = versionProps.getProperty("HOTFIX", "0").toInt()
// Optional letter suffix, e.g. 110 -> "a" gives versionName 1.1.0.29a. One-fix-per-build
// cycles keep BUILD and versionCode identical between letters, so every letter installs over
// the previous one as a normal in-place update; Android never compares versionName.
val vRevision = versionProps.getProperty("REVISION", "").trim()
val appVersionName = "$vMajor.$vMinor.$vPatch.$vHotfix$vRevision"

android {
    namespace = "com.neroturbo.swap"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "28.2.13676358"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.neroturbo.swap"
        minSdk = 30
        targetSdk = 37
        versionCode = vBuild
        versionName = appVersionName
        // Kept so the Dart side can label both numbers correctly even if they ever diverge
        // again. Today they are the same value; About shows RELEASE_BUILD as the build.
        buildConfigField("int", "RELEASE_BUILD", vBuild.toString())
        // The letter makes the running binary identifiable at a glance. About renders
        // "Build <RELEASE_BUILD><REVISION>", so a screenshot proves which letter is installed.
        buildConfigField("String", "REVISION", "\"$vRevision\"")
        // Used only by the separately packaged Android instrumentation tests.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DCMAKE_JOB_POOLS=compile=1;link=1",
                    "-DCMAKE_JOB_POOL_COMPILE=compile",
                    "-DCMAKE_JOB_POOL_LINK=link"
                )
                cppFlags += "-std=c++17"
            }
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("normal") {
            dimension = "edition"
            buildConfigField("boolean", "IS_NORMAL_EDITION", "true")
        }
        create("pro") {
            dimension = "edition"
            buildConfigField("boolean", "IS_NORMAL_EDITION", "false")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Pin the signing key to the copy inside the workspace.
            //
            // The default debug keystore lives in ~/.android, which is NOT part of the
            // persisted workspace, so a sandbox reset silently regenerates it. That produced
            // build 85 with a different certificate from builds 81-84: the APK would not
            // install over the previous version, and the forced uninstall deleted every
            // downloaded model. Reading the fingerprint from a stable path makes that
            // impossible to repeat.
            fun requireSigningEnv(name: String): String =
                System.getenv(name)?.takeIf { it.isNotBlank() }
                    ?: error("Missing required release signing env var: $name")

            val ksPath = requireSigningEnv("TURBOSWAP_KEYSTORE")
            val ksFile = file(ksPath)
            if (!ksFile.exists()) {
                error("Release keystore not found at TURBOSWAP_KEYSTORE=$ksPath")
            }

            signingConfig = signingConfigs.create("releaseSigning").apply {
                storeFile = ksFile
                storePassword = requireSigningEnv("TURBOSWAP_STORE_PASS")
                keyAlias = requireSigningEnv("TURBOSWAP_KEY_ALIAS")
                keyPassword = requireSigningEnv("TURBOSWAP_KEY_PASS")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric downloads its instrumented Android framework from Maven Central.
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        // Keep all code and features, but compress DEX for the temporary
        // download host's 100 MB limit.
        dex {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/androidx/**",
                "DebugProbesKt.bin"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests. The android.jar stub throws on every call, which
    // silently turned every JSON-parsing test into a parser-throws test.
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn("syncChangelogJson")
}

tasks.register("syncChangelogJson") {
    doLast {
        val md = rootProject.file("../CHANGELOG.md").readText()
        val entries = mutableListOf<String>()
        // The build token accepts an optional revision letter (110a) because the
        // one-fix-per-build cycle shares one versionCode between letters. Without it every
        // lettered entry would be silently skipped and About would advertise the last full build.
        val headerRegex = Regex("""^## \[(.+?)\] - Build (\d+[a-z]?) — (\S+) \((.+?)\)$""", RegexOption.MULTILINE)
        val allMatches = headerRegex.findAll(md).toList()
        val count = minOf(6, allMatches.size)
        for (i in 0 until count) {
            val m = allMatches[i]
            val start = m.range.last + 1
            val end = if (i + 1 < allMatches.size) allMatches[i + 1].range.first else md.indexOf("---\n\n## Planned").let { if (it > start) it else md.length }
            val body = md.substring(start, end).trim()
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
            entries += """{"version":"${m.groupValues[1]}","build":"${m.groupValues[2]}","date":"${m.groupValues[3]}","title":"${m.groupValues[4]}","notes":"$body"}"""
        }
        val assetDir = file("src/main/assets")
        assetDir.mkdirs()
        file("src/main/assets/changelog.json").writeText("[\n  " + entries.joinToString(",\n  ") + "\n]\n")
        println("Synced ${entries.size} changelog entries to assets/changelog.json")
    }
}
