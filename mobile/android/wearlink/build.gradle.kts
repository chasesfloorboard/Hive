plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

// The tiny shared contract between the phone app (:app) and the watch app (:wear): the Data Layer
// paths, the transport commands, and the serialized now-playing + up-next payload. Kept minimal and
// dependency-light so the watch APK stays lean.
android {
    namespace = "com.local.hive.mobile.wearlink"
    compileSdk = 37
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.all { it.testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } } }
}

dependencies {
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}
