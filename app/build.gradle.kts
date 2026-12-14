import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.exists()) {
        localPropsFile.inputStream().use { load(it) }
    }
}

fun getConfigValue(key: String, default: String = ""): String {
    return (System.getenv(key) ?: localProps.getProperty(key) ?: default)
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
}

android {
    namespace = "com.anyvideodownloader"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.anyvideodownloader"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }

        // Load checkout/license config from environment variables or local.properties
        // so personal account identifiers are never committed to public repositories.
        buildConfigField("String", "PADDLE_CHECKOUT_URL", "\"${getConfigValue("PADDLE_CHECKOUT_URL")}\"")
        buildConfigField("String", "LICENSE_VERIFY_URL", "\"${getConfigValue("LICENSE_VERIFY_URL")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required by youtubedl-android on AGP 8+ so bundled native binaries
            // (libpython.so, libffmpeg.so) are extracted to nativeLibraryDir.
            useLegacyPackaging = true
        }
    }

    buildTypes {
        debug {
            // Fall back to Yandex official demo units in debug builds when local.properties
            // does not specify custom Ad Unit IDs (safe for open-source contributors).
            buildConfigField("String", "YANDEX_BANNER_AD_UNIT_ID", "\"${getConfigValue("YANDEX_BANNER_AD_UNIT_ID", "demo-banner-yandex")}\"")
            buildConfigField("String", "YANDEX_INTERSTITIAL_AD_UNIT_ID", "\"${getConfigValue("YANDEX_INTERSTITIAL_AD_UNIT_ID", "demo-interstitial-yandex")}\"")
            buildConfigField("String", "YANDEX_REWARDED_AD_UNIT_ID", "\"${getConfigValue("YANDEX_REWARDED_AD_UNIT_ID", "demo-rewarded-yandex")}\"")
            buildConfigField("String", "YANDEX_APP_OPEN_AD_UNIT_ID", "\"${getConfigValue("YANDEX_APP_OPEN_AD_UNIT_ID", "demo-appopenad-yandex")}\"")
        }
        release {
            buildConfigField("String", "YANDEX_BANNER_AD_UNIT_ID", "\"${getConfigValue("YANDEX_BANNER_AD_UNIT_ID")}\"")
            buildConfigField("String", "YANDEX_INTERSTITIAL_AD_UNIT_ID", "\"${getConfigValue("YANDEX_INTERSTITIAL_AD_UNIT_ID")}\"")
            buildConfigField("String", "YANDEX_REWARDED_AD_UNIT_ID", "\"${getConfigValue("YANDEX_REWARDED_AD_UNIT_ID")}\"")
            buildConfigField("String", "YANDEX_APP_OPEN_AD_UNIT_ID", "\"${getConfigValue("YANDEX_APP_OPEN_AD_UNIT_ID")}\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // On-Device Video Downloader Engine (Python 3.11 + modern yt-dlp + FFmpeg)
    val youtubedlAndroid = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlAndroid")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedlAndroid")

    // Yandex Mobile Ads SDK + Unity Ads Mediation Adapter (Unity waterfall managed in Yandex)
    implementation("com.yandex.android:mobileads:8.6.0")
    implementation("com.yandex.ads.mediation:mobileads-unityads:4.20.0.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}