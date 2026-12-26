plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("io.github.takahirom.roborazzi")
}

// Sign in with Google needs the owner's Firebase config (docs/FIREBASE_SETUP.md). Without app/google-services.json the
// build is guest-only: the app shows that sign-in isn't set up and never pretends to sign in.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

// 4.16.1 draws RenderEffects and AGSL on SDK 35 (liquid glass tests). The widget motion test needs the older clock:
// ./gradlew :app:testDebugUnitTest --tests app.Nana.WidgetMotionTest -Pnana.robolectric=4.13
val robolectric = providers.gradleProperty("nana.robolectric").getOrElse("4.16.1")

android {
    namespace = "app.Nana"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.Nana"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "0.12.0"
        // Online Party: rooms and introductions only (backend/nana-party). Music goes directly between the phones.
        buildConfigField("String", "PARTY_SERVICE_URL", "\"https://nana-party.nimazohdi06.workers.dev\"")
        // WebRTC ships native code for each processor type; Android phones use these two.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // Use the original key for local upgrade testing when it has been supplied privately.
        // Public clones use the Android Gradle plugin's default debug key.
        val localUpgradeKey = rootProject.file("signing/debug.keystore")
        if (localUpgradeKey.isFile) {
            getByName("debug") {
                storeFile = localUpgradeKey
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so it can be side-loaded for local testing. Not for distribution.
            signingConfig = signingConfigs.getByName("debug")
        }
        // Release-like, non-debuggable and profileable build that Macrobenchmark measures (see :benchmark).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFiles("benchmark-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1536m"
                // A fresh process per class: several Android versions in one process keep each runtime's memory.
                it.setForkEvery(1)
                // Robolectric's Conscrypt TLS server (Nana Party loopback tests) reflects into java.net on JDK 17.
                it.jvmArgs("--add-opens", "java.base/java.net=ALL-UNNAMED")
                it.systemProperty("perf.label", System.getProperty("perf.label") ?: "run")
                it.systemProperty("nana.robolectric", robolectric)
                it.systemProperty("nana.film", System.getProperty("nana.film") ?: "0")
            }
        }
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.8.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    // Optional Sign in with Google: Credential Manager + Google ID + Firebase Authentication (no analytics, no ads).
    implementation(platform("com.google.firebase:firebase-bom:33.6.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    // Online Party: WebRTC data channels (BSD-3-Clause prebuilt) and the service's HTTPS/WebSocket client (already used by Coil).
    implementation("io.github.webrtc-sdk:android:144.7559.15")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Installs the Baseline Profile generated by :benchmark (no effect until a profile is added).
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    // JankStats for the hidden Performance overlay (created only while the overlay is on).
    implementation("androidx.metrics:metrics-performance:1.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:$robolectric")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Nana Party: real Media3 extractors and Robolectric codec shadows for loopback range-read tests.
    testImplementation("androidx.media3:media3-test-utils:1.4.1")
    testImplementation("androidx.media3:media3-test-utils-robolectric:1.4.1")
    // Online Party: a real WebRTC engine for the JVM (test only; the app ships webrtc-sdk's Android build).
    testImplementation("dev.onvoid.webrtc:webrtc-java:1.0.2")
    testRuntimeOnly("dev.onvoid.webrtc:webrtc-java:1.0.2:linux-x86_64")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.26.0")
}
