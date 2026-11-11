import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing comes from keystore.properties (git-ignored) or environment variables:
// PANO_KEYSTORE_FILE, PANO_KEYSTORE_PASSWORD, PANO_KEY_ALIAS, PANO_KEY_PASSWORD.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(propName: String, envName: String): String? =
    keystoreProps.getProperty(propName) ?: System.getenv(envName)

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

    val releaseStoreFile = signingValue("storeFile", "PANO_KEYSTORE_FILE")
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("storePassword", "PANO_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "PANO_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "PANO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Falls back to the debug key ONLY when no release keystore is configured.
            // Such an APK is installable for testing but must not be published.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
