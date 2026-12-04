plugins {
    id("com.android.application") version "9.4.1" apply false
    id("com.android.asset-pack") version "9.4.1" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

// Asset packs are configured for an entire application, not per build type.
// Keep development completely bundled and production Play bundles split.
val requestedNames = gradle.startParameter.taskNames.map { it.substringAfterLast(':').lowercase() }
val requestedRelease = requestedNames.any { "release" in it }
val requestedDebug = requestedNames.any { "debug" in it }
require(!(requestedRelease && requestedDebug)) {
    "Build debug and release delivery in separate Gradle invocations."
}
val deliveryMode = providers.gradleProperty("yoruDelivery").orNull
    ?: if (requestedRelease) "play" else "debug"
require(deliveryMode in setOf("debug", "play", "standalone")) {
    "yoruDelivery must be debug, play or standalone."
}
require(!requestedDebug || deliveryMode == "debug") {
    "Debug tasks require -PyoruDelivery=debug so their complete artwork stays bundled."
}
require(!requestedRelease || deliveryMode != "debug") {
    "Release tasks require -PyoruDelivery=play or -PyoruDelivery=standalone."
}
require(!(deliveryMode == "play" && requestedNames.any { it == "assemblerelease" || it == "installrelease" })) {
    "A Play base APK is incomplete. Use -PyoruDelivery=standalone :app:assembleRelease for a complete APK, or :app:bundleRelease for Play."
}
require(!(deliveryMode == "standalone" && requestedNames.any { it == "bundlerelease" })) {
    "Use -PyoruDelivery=play :app:bundleRelease for Google Play; standalone mode is for a complete APK."
}
extra["yoruDeliveryMode"] = deliveryMode

