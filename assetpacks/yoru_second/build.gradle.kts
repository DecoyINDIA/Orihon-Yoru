plugins { id("com.android.asset-pack") }

assetPack {
    packName.set("yoru_second")
    dynamicDelivery { deliveryType.set("install-time") }
}

tasks.matching { it.name != "clean" && it.group != "help" }.configureEach {
    dependsOn(":app:prepareReleaseArt")
}
