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

// VERSION at the repo root is the single source of truth for the version.
val appVersion: String = rootProject.file("../VERSION").readText().trim()
val appVersionCode: Int = run {
    val m = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(appVersion)
    val parts = m?.groupValues?.drop(1)?.map { it.toInt() }
    if (parts == null || parts[1] >= 100 || parts[2] >= 100) {
        throw GradleException("VERSION must be X.Y.Z with minor and patch below 100, found: '$appVersion'")
    }
    parts[0] * 10000 + parts[1] * 100 + parts[2]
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
        versionCode = appVersionCode
        versionName = appVersion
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

dependencies {
    testImplementation("junit:junit:4.13.2")
}
