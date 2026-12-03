plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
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
    sourceSets.getByName("release").assets.directories.add(layout.buildDirectory.dir("generated/yoruAssets/release").get().asFile.path)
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
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/production/prepare_app_assets.py", "--include-provisional", "--output",
        layout.buildDirectory.dir("generated/yoruAssets/debug").get().asFile)
    inputs.file(rootProject.file("catalogue/catalogue.json"))
    inputs.file(rootProject.file("release/PRIVACY_POLICY.md"))
    inputs.dir(rootProject.file("artwork"))
    inputs.files(rootProject.file("tools/production/prepare_app_assets.py"), rootProject.file("tools/production/validate_production.py"))
    outputs.dir(layout.buildDirectory.dir("generated/yoruAssets/debug"))
}
val verifyReleaseContent = tasks.register<Exec>("verifyReleaseContent") {
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/production/validate_production.py", "--release")
}
val prepareReleaseArt = tasks.register<Exec>("prepareReleaseArt") {
    dependsOn(verifyReleaseContent)
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/production/prepare_app_assets.py", "--release", "--output",
        layout.buildDirectory.dir("generated/yoruAssets/release").get().asFile)
    inputs.file(rootProject.file("catalogue/catalogue.json"))
    inputs.file(rootProject.file("release/PRIVACY_POLICY.md"))
    inputs.dir(rootProject.file("artwork"))
    inputs.files(rootProject.file("tools/production/prepare_app_assets.py"), rootProject.file("tools/production/validate_production.py"))
    outputs.dir(layout.buildDirectory.dir("generated/yoruAssets/release"))
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(prepareDebugArt) }
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(prepareReleaseArt) }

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

