plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.lockstudio.depth"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.lockstudio.depth"
        minSdk = 28
        targetSdk = 34
        // [BARU] Identify the edge-to-edge gesture update.
        // [BARU] Automatic widget access and live data.
        // [BARU] Unified widget access and page navigation.
        // [BARU] Real-source widget detection.
        // [BARU] Scrollable notification conversation reading.
        // [BARU] Source identity on every notification card.
        // [BARU] Playback-only automatic music widget.
        // [BARU] Separate social chat conversations.
        // [BARU] Media widget only and structured notification reader.
        // [BARU] Replacement clock gallery and system-language improvements.
        // [BARU] Refined face geometry, live widgets and independent sound events.
        // [BARU] Functional live Edit sliders and simplified clock gallery.
        // [BARU] Two synthesized WAV sounds supplied by the user.
        // [BARU] New supplied iOS notification card design.
        // [BARU] Unified iOS notification reader and conversation presentation.
        // [BARU] In-app update client and verified release metadata.
        // [BARU] System language and transparent accessories.
        // [BARU] Test update, keeping the existing signing configuration.
        // [BARU] Monotonic update after v15.1 (113).
        // [BARU] Native-outline Magazine fix is an installable upgrade.
        // [BARU] Depth layer and manual geometry repair.
        // [BARU] Shared three-mode depth mask and restored curve.
        // [BARU] Deterministic Auto Fit fallback after rejected candidates.
        // [BARU] True Magazine contour layout with independent glyph fitting.
        // [BARU] Eight original adaptive digital presets.
        // [BARU] Six original artistic digit alphabets.
        // [BARU] Three independently sculpted monoline adaptive clocks.
        // [BARU] Preserve all three mode-specific Auto Fit choices in presets.
        // [BARU] Adaptive Contour mode naming; retain existing settings and signing.
        // [BARU] Keep active-mode Auto Fit visible and preserve it during geometry reset.
        // [BARU] Deterministic release of replaced Now Bar album bitmaps.
        // [BARU] Shared display geometry, wake timing, privacy and wallpaper pacing.
        // [BARU] Complete Adaptive Tall fit and renderer lifecycle cleanup.
        // [BARU] Adaptive Oval notification capsules, shared live and studio.
        // [BARU] Guard notification geometry before Canvas rendering.
        // [BARU] V16 preview for validation; retain application ID and signing.
        // [BARU] Auto Fit/widget parity update remains compatible with stable signing.
        // [BARU] Conversation tap-to-expand and inbox notification reading.
        // [BARU] Single-source Now Bar parity for live and preview rendering.
        versionCode = 210 // [BARU] After 17.0.2 (208), whose updater is part of this one.
        versionName = "17.1.0-beta2" // [BARU] Studio Connect: works together with the launcher.
    }
    // [BARU] Optional owner-managed stable signing credentials from Actions secrets.
    // Never store a private signing key in repository source or APK.
    val stableKey = System.getenv("LOCKSTUDIO_SIGNING_FILE")
    if (!stableKey.isNullOrBlank()) {
        signingConfigs.create("stableUpdate") {
            storeFile = file(stableKey)
            storePassword = System.getenv("LOCKSTUDIO_SIGNING_STORE_PASSWORD")
            keyAlias = System.getenv("LOCKSTUDIO_SIGNING_KEY_ALIAS")
            keyPassword = System.getenv("LOCKSTUDIO_SIGNING_KEY_PASSWORD")
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("stableUpdate")
        // [BARU] Use the same update certificate for non-debuggable packages.
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("stableUpdate")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
dependencies {
    testImplementation("junit:junit:4.13.2") // [BARU] Frame policy regression tests.
    testImplementation("org.json:json:20240303") // [BARU] Real JSON for preset round-trip tests.
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    // [BARU] Local semantic scene segmentation.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // [BARU] Bundled on-device image classification, including the Baby label.
    implementation("com.google.mlkit:image-labeling:17.0.9")
}
