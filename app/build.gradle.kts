plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val deliveryMode = rootProject.extra["yoruDeliveryMode"] as String
val playDelivery = deliveryMode == "play"
val releaseAssets = layout.buildDirectory.dir(
    if (deliveryMode == "standalone") "generated/yoruAssets/standalone-release" else "generated/yoruAssets/release")
val packAssetDirectories = listOf("yoru_first", "yoru_second").map {
    rootProject.file("assetpacks/$it/src/main/assets")
}

// Yoru has its own upload identity. No Orihon key or credential is inherited.
val signingNames = listOf("YORU_KEYSTORE", "YORU_KEYSTORE_PASSWORD", "YORU_KEY_ALIAS", "YORU_KEY_PASSWORD")
val signingValues = signingNames.map { providers.environmentVariable(it).orNull }
require(signingValues.all { it.isNullOrBlank() } || signingValues.all { !it.isNullOrBlank() }) {
    "Set all four YORU signing variables or leave them all unset."
}

android {
    namespace = "com.orihon.yoru"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "36.0.0"
    if (playDelivery) assetPacks += listOf(":yoru_first", ":yoru_second")
    defaultConfig {
        applicationId = "com.orihon.yoru"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (signingValues.all { !it.isNullOrBlank() }) {
        signingConfigs.create("publisher") {
            storeFile = rootProject.file(signingValues[0]!!)
            storePassword = signingValues[1]
            keyAlias = signingValues[2]
            keyPassword = signingValues[3]
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-preview"
        }
        release {
            signingConfig = signingConfigs.findByName("publisher")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // Development studies have a separate source directory and can never be
    // inherited through main assets by a release build.
    sourceSets.getByName("debug").assets.directories.add(layout.buildDirectory.dir("generated/yoruAssets/debug").get().asFile.path)
    sourceSets.getByName("release").assets.directories.add(releaseAssets.get().asFile.path)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    lint { abortOnError = true; checkReleaseBuilds = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val prepareDebugArt = tasks.register<Exec>("prepareDebugArt") {
    doFirst { check(deliveryMode == "debug") { "Use a separate debug invocation (or -PyoruDelivery=debug) for a complete bundled development app." } }
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/production/prepare_app_assets.py", "--include-provisional", "--output",
        layout.buildDirectory.dir("generated/yoruAssets/debug").get().asFile)
    inputs.property("deliveryMode", deliveryMode)
    inputs.file(rootProject.file("catalogue/catalogue.json"))
    inputs.file(rootProject.file("release/PRIVACY_POLICY.md"))
    inputs.file(rootProject.file("production/ledger.json"))
    inputs.dir(rootProject.file("artwork"))
    inputs.files(rootProject.file("tools/production/prepare_app_assets.py"), rootProject.file("tools/production/validate_production.py"),
        rootProject.file("tools/production/delivery_layout.py"))
    outputs.dir(layout.buildDirectory.dir("generated/yoruAssets/debug"))
}
val verifyReleaseContent = tasks.register<Exec>("verifyReleaseContent") {
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/production/validate_production.py", "--release")
}
val prepareReleaseArt = tasks.register<Exec>("prepareReleaseArt") {
    dependsOn(verifyReleaseContent)
    workingDir(rootProject.projectDir)
    doFirst { check(deliveryMode in setOf("play", "standalone")) { "Release requires -PyoruDelivery=play or -PyoruDelivery=standalone; no development assets may enter a release." } }
    commandLine("python3", "tools/production/prepare_app_assets.py", "--release", "--delivery",
        if (playDelivery) "install-time" else "bundled", "--output", releaseAssets.get().asFile,
        "--report", layout.buildDirectory.file("reports/delivery/$deliveryMode.json").get().asFile)
    inputs.property("deliveryMode", deliveryMode)
    inputs.file(rootProject.file("catalogue/catalogue.json"))
    inputs.file(rootProject.file("release/PRIVACY_POLICY.md"))
    inputs.file(rootProject.file("production/ledger.json"))
    inputs.dir(rootProject.file("artwork"))
    inputs.files(rootProject.file("tools/production/prepare_app_assets.py"), rootProject.file("tools/production/validate_production.py"),
        rootProject.file("tools/production/delivery_layout.py"))
    outputs.dir(releaseAssets)
    if (playDelivery) outputs.dirs(packAssetDirectories)
    outputs.file(layout.buildDirectory.file("reports/delivery/$deliveryMode.json"))
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(prepareDebugArt) }
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(prepareReleaseArt) }
tasks.matching { it.name == "packageRelease" || it.name == "assembleRelease" || it.name == "installRelease" }.configureEach {
    doFirst { check(deliveryMode == "standalone") { "Use -PyoruDelivery=standalone :app:assembleRelease; a Play base APK does not contain the wallpaper packs." } }
}
tasks.matching { it.name in setOf("packageReleaseBundle", "signReleaseBundle", "bundleRelease") }.configureEach {
    doFirst { check(playDelivery) { "Google Play release bundles require -PyoruDelivery=play and both install-time artwork packs." } }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.11.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

