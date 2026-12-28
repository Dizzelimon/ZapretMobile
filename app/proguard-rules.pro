# Keep all JNI bridges and native method signatures intact
-keep class com.zapretmobile.app.nativebridge.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep WorkManager worker
-keep class com.zapretmobile.app.sync.FlowsealSyncWorker { *; }

# Keep Services & TileService
-keep class com.zapretmobile.app.vpn.ZapretVpnService { *; }
-keep class com.zapretmobile.app.vpn.ZapretTileService { *; }

# OkHttp optional warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
