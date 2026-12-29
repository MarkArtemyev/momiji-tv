plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

apply(from = rootProject.file("../gradle/release-signing.gradle"))

android {
    namespace = "app.momiji.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.momiji.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "0.7.0"
        testInstrumentationRunner = "app.momiji.tv.VpnRouteCheck"
    }

    buildFeatures { buildConfig = true }
    sourceSets.getByName("main").java.srcDir("../../momiji-network-core/src/main/kotlin")
    sourceSets.getByName("main").java.srcDir("../../momiji-updates/src/main/kotlin")
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
    packaging.jniLibs.excludes += setOf("**/libwg-quick.so", "**/libwg.so")
}

dependencies {
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.media3:media3-exoplayer:1.8.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.8.1")
    implementation("androidx.media3:media3-ui:1.8.1")
    implementation("androidx.media3:media3-session:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
