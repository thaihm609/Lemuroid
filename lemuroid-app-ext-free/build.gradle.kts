plugins {
    id("com.android.library")
    id("kotlin-android")
    id("kotlin-kapt")
}

android {
    kotlinOptions {
        jvmTarget = "17"
    }
    namespace = "com.swordfish.lemuroid.ext"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        // Azure "Application (client) ID" used for OneDrive save sync.
        // Set it in gradle.properties: lemuroid.onedriveClientId=xxxxxxxx-xxxx-...
        val oneDriveClientId = (project.findProperty("lemuroid.onedriveClientId") as String?)?.trim() ?: ""
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"$oneDriveClientId\"")
    }
}

dependencies {
    implementation(project(":retrograde-util"))
    implementation(project(":retrograde-app-shared"))

    implementation(deps.libs.retrofit)
    implementation(deps.libs.okHttp3)
    implementation(deps.libs.kotlinxCoroutinesAndroid)
}
