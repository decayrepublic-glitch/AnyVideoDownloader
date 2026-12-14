# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep youtubedl-android / FFmpeg wrapper classes and JSON models
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }

# Keep Yandex Mobile Ads & Unity Ads Mediation Adapter classes
-keep class com.yandex.mobile.ads.** { *; }
-keep class com.yandex.ads.mediation.** { *; }
-keep class com.unity3d.** { *; }

# Strip debug/verbose logging calls in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
