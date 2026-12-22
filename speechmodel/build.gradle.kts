// The speech model of the Complete edition. Google Play delivers it as an
// install-time asset pack; the APK of the "complete" flavor contains it directly.
plugins {
    alias(libs.plugins.android.asset.pack)
}

assetPack {
    packName = "speechmodel"
    dynamicDelivery {
        deliveryType = "install-time"
    }
}
