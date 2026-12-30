plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.example.fitdash"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.fitdash"
        minSdk = 26
        targetSdk = 35
        // Above 20, which is the DEXA build 1.0.1, so this installs over either of them
        versionCode = 30
        versionName = "1.1.3"
        // Phones have been ARM for years, and x86_64 is for the emulator. Leaving out 32-bit Intel keeps the scanner from adding more than it has to.
        // The web client ID for Google Drive backups, if this build comes with one. It isn't a secret. Without it, the button stays off until one is typed in the app.
        val googleClient = (providers.gradleProperty("googleWebClientId").orNull ?: System.getenv("GOOGLE_WEB_CLIENT_ID")).orEmpty().filter { it.isLetterOrDigit() || it in ".-" }
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleClient\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    System.getenv("KEYSTORE_FILE")?.let { path ->
        signingConfigs.getByName("debug") {
            storeFile = file(path)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }
    // There's one kind of build, and it's the one on your phone. Android runs a debuggable app without most of its optimizations, which shows in every animation.
    buildTypes { getByName("debug") { isDebuggable = false } }
    // Both belong to builds for the Play Store and would only take time here. The same checks run on their own as lintDebug, see build.yml.
    lint { checkReleaseBuilds = false; textReport = true }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // For the tests that run the real database and screens
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Says in the log what went wrong, not just where
        unitTests.all { it.testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
    }
}

dependencies {
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    // Room brings it along. Named here because the app wraps it, to keep a copy of a damaged data file.
    implementation("androidx.sqlite:sqlite-framework:2.6.0")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    // The glass in the Liquid Glass template: bends and lights what's behind it. Apache 2.0.
    implementation("dev.chrisbanes.haze:haze:2.2.0")
    implementation("dev.chrisbanes.haze:haze-glass:2.2.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Google Drive backups: the account sheet, and the permission for FitDash's own hidden folder. Only used once you sign in.
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    // The barcode scanner. ML Kit's model is part of the app, so scanning works offline and right after installing.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // Reads Nutrition Facts labels, with its model in the app as well. Only the Latin letters.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // The type CameraX answers with when the light is switched. The compiler has to know it.
    compileOnly("com.google.guava:guava:31.1-android")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Android's own JSON classes are empty stubs in unit tests
    testImplementation("org.json:json:20240303")
    // Runs the database migration on a real SQLite in unit tests
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")
}
