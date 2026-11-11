plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.abdullahkaraman.pano"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.abdullahkaraman.pano"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
