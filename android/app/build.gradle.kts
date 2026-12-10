import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing: every app has its own release AND debug key (see the design repo's
// publishing rules). Both come from keystore.properties in android/ (local,
// gitignored; the keys live in ~/.android-keys, encrypted backups in
// tower-configs). Builds that make an APK refuse to run without the key they
// need: never the shared Android debug key.
val keys: Properties? = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
val hasRelease = keys?.getProperty("storeFile") != null
val hasDebug = keys?.getProperty("debug.storeFile") != null

gradle.taskGraph.whenReady {
    val apk = Regex("^(assemble|package|install|bundle)(Debug|Release)$")
    val mine = allTasks.filter { it.project == project && apk.matches(it.name) }
    if (!hasRelease && mine.any { it.name.contains("Release") })
        throw GradleException("Release builds need the OpenPad release key in android/keystore.properties.")
    if (!hasDebug && mine.any { it.name.contains("Debug") })
        throw GradleException("Debug builds need the OpenPad debug key (debug.* entries) in android/keystore.properties.")
}

android {
    namespace = "app.openpad"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.openpad"
        minSdk = 33 // Android 13: modern Bluetooth APIs only
        targetSdk = 36
        versionCode = 14
        versionName = "0.4.5"
    }

    signingConfigs {
        if (hasRelease) create("release") {
            storeFile = file(keys!!.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
        if (hasDebug) getByName("debug") {
            storeFile = file(keys!!.getProperty("debug.storeFile"))
            storePassword = keys.getProperty("debug.storePassword")
            keyAlias = keys.getProperty("debug.keyAlias")
            keyPassword = keys.getProperty("debug.keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            manifestPlaceholders["appLabel"] = "OpenPad"
        }
        // Local test build: installs next to the real app (own package, data and icon label),
        // signed with the debug key.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "OpenPad Debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Privacy: don't embed the (Google-readable) dependency metadata block in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // The app is English only: drop the libraries' translations (~117 KB).
    androidResources {
        localeFilters += listOf("en")
    }

    packaging {
        // kotlin_builtins are only read by kotlin-reflect (not used). The libraries' license
        // texts (META-INF/androidx, AL2.0, LGPL2.1) stay in the APK: Apache 2.0 asks for them.
        resources.excludes += setOf(
            "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json",
            "kotlin/**.kotlin_builtins",
        )
        resources.pickFirsts += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.11.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Health Connect: on-device health store (Android 14+ built in). No network.
    implementation("androidx.health.connect:connect-client:1.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
