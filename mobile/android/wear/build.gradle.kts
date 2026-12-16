plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Hive for Wear OS — a standalone watch app (its own icon on the watch). Phase 1 is the
// branded shell + navigation; phone→watch library sync and on-watch offline playback follow.
android {
    // No lint pass on release builds: it cost ~2 minutes of every update and repeats what the unit tests and
    // compiles (both editions) already check. Run lint on purpose with `gradlew lint` when wanted.
    lint { checkReleaseBuilds = false }
    namespace = "com.local.hive.mobile.wear"
    compileSdk = 37

    defaultConfig {
        // Same base applicationId as the phone app, so the watch app is recognised as Hive's
        // Wear OS counterpart. It ships as its own APK and installs on the watch, not the phone.
        applicationId = "com.local.hive.mobile"
        minSdk = 30 // Wear OS 3+
        targetSdk = 34
        versionCode = 340
        versionName = "3.0.178"
    }

    // Same single key as the phone app (HIVE_KEYSTORE on CI, else the PC's debug key).
    signingConfigs {
        System.getenv("HIVE_KEYSTORE")?.takeIf { it.isNotBlank() }?.let { path ->
            create("hive") { storeFile = file(path); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("hive") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.play.services.wearable)
    implementation(libs.androidx.core.ktx) // NotificationCompat for the Ongoing Activity
    // The "proper Wear way" to glance at Hive without opening it: a media Tile + an Ongoing Activity.
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material)
    implementation(libs.wear.ongoing)
    implementation(libs.wear.watchface.complications.data.source) // Hive icon pinned on the watch face
    implementation(libs.palette) // accent colour pulled from the cover art
    implementation("androidx.wear:wear:1.3.0") // AmbientLifecycleObserver — always-on / ambient mode
    implementation("androidx.concurrent:concurrent-futures:1.2.0") // CallbackToFutureAdapter for the Tile
    implementation(project(":wearlink"))
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation("androidx.wear.tiles:tiles-renderer:1.6.2") // renders the Tile for the debug preview
    testImplementation(libs.junit)
    testImplementation("org.json:json:20231013") // real org.json on the JVM so WearUpdateCheck.parse is unit-testable
}
