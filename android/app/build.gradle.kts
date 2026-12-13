plugins {
    id("com.android.application")
}

android {
    namespace = "rocks.openmusic.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "rocks.openmusic.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
