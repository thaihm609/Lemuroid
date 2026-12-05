plugins {
    id("com.android.library")
    id("kotlin-android")
}

// OneDrive save sync, shared by the "free" and "play" flavors.
android {
    kotlinOptions {
        jvmTarget = "17"
    }
    namespace = "com.swordfish.lemuroid.ext.onedrive"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        // Azure "Application (client) ID". Set it in gradle.properties or with
        // -Plemuroid.onedriveClientId=... (the GitHub workflow uses a secret).
        val oneDriveClientId = (project.findProperty("lemuroid.onedriveClientId") as String?)?.trim() ?: ""
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"$oneDriveClientId\"")
    }
}

dependencies {
    implementation(project(":retrograde-util"))
    implementation(project(":retrograde-app-shared"))

    implementation(deps.libs.okHttp3)
    implementation(deps.libs.kotlinxCoroutinesAndroid)
}
