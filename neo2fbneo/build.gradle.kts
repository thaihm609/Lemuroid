plugins {
    id("com.android.application")
    id("kotlin-android")
}

android {
    namespace = "com.swordfish.neo2fbneo"

    defaultConfig {
        applicationId = "com.swordfish.neo2fbneo"
        versionCode = 1
        versionName = "1.0"
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    signingConfigs {
        maybeCreate("debug").apply {
            storeFile = file("$rootDir/debug.keystore")
        }
    }
}
