plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
apply(from = rootProject.file("../gradle/release-signing.gradle"))

android {
    namespace = "app.momiji.home"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.momiji.home"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "0.6.0"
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
