plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/app"))

android {
    namespace = "com.fire17.labapp"
    compileSdk = 35

    buildFeatures { buildConfig = true; compose = true }

    defaultConfig {
        applicationId = "com.fire17.labapp"
        minSdk = 29
        targetSdk = 35
        versionName = "0.1.0"
        versionCode = 1
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
            // REQUIRED (genie-link-apk): iroh-ffi ships JNA desktop binaries inside the AAR that Android never loads.
            excludes += setOf(
                "/win32-x86-64/**", "/win32-x86/**",
                "/darwin-aarch64/**", "/darwin-x86-64/**", "/darwin/**",
                "/linux-x86-64/**", "/linux-aarch64/**", "/linux-arm/**",
            )
        }
    }

    // Optional signing from the environment (CI secrets). When any of the four is missing, the debug
    // build falls back to the SDK's default debug key. No keystore is ever committed to this repo.
    val ksPath = System.getenv("LABAPP_KEYSTORE_PATH")
    val ksPass = System.getenv("LABAPP_KEYSTORE_PASSWORD")
    val ksAlias = System.getenv("LABAPP_KEY_ALIAS")
    val keyPass = System.getenv("LABAPP_KEY_PASSWORD")
    val envSigning = listOf(ksPath, ksPass, ksAlias, keyPass).all { !it.isNullOrBlank() }
    signingConfigs {
        if (envSigning) create("env") {
            storeFile = file(ksPath!!)
            storePassword = ksPass
            keyAlias = ksAlias
            keyPassword = keyPass
        }
    }

    buildTypes {
        getByName("debug") { if (envSigning) signingConfig = signingConfigs.getByName("env") }
        getByName("release") { isMinifyEnabled = false }
    }

    lint { checkReleaseBuilds = false }

    // Snapshot parsing, storage ring, frame codec and notify rules are tested on the JVM: ./gradlew :app:testDebugUnitTest
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("computer.iroh:iroh-android:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a stub on the JVM; the real one makes the parsing tests meaningful.
    testImplementation("org.json:json:20231013")
}
