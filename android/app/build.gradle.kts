import java.util.Properties

plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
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
val vBuild = versionProps.getProperty("BUILD", "12").toInt()
val appVersionName = "$vMajor.$vMinor.$vPatch"

android {
    namespace = "com.neroturbo.swap"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.neroturbo.swap"
        minSdk = 30
        targetSdk = 37
        versionCode = vBuild
        versionName = appVersionName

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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn("syncChangelogJson")
}

tasks.register("syncChangelogJson") {
    doLast {
        val md = rootProject.file("../CHANGELOG.md").readText()
        val entries = mutableListOf<String>()
        val headerRegex = Regex("""^## \[(.+?)\] - Build (\d+) — (\S+) \((.+?)\)$""", RegexOption.MULTILINE)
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
            entries += """{"version":"${m.groupValues[1]}","build":${m.groupValues[2]},"date":"${m.groupValues[3]}","title":"${m.groupValues[4]}","notes":"$body"}"""
        }
        val assetDir = file("src/main/assets")
        assetDir.mkdirs()
        file("src/main/assets/changelog.json").writeText("[\n  " + entries.joinToString(",\n  ") + "\n]\n")
        println("Synced ${entries.size} changelog entries to assets/changelog.json")
    }
}
