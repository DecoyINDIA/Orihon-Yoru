plugins { id("com.android.asset-pack") }

assetPack {
    packName.set("yoru_first")
    dynamicDelivery { deliveryType.set("install-time") }
}

// The pack plugin reads its conventional src/main/assets directory. It is
// generated only by the same fully gated preparation task as the base catalogue.
tasks.matching { it.name != "clean" && it.group != "help" }.configureEach {
    dependsOn(":app:prepareReleaseArt")
}
