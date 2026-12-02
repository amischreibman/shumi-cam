plugins {
    id("com.android.application")
}

// Release signing: secrets are read from ~/.gradle/gradle.properties or from environment
// variables with the same names. Nothing secret is stored in the project or in Git.
// If the secrets are missing, the release build is left unsigned instead of failing.
fun signingValue(name: String): String? =
    providers.gradleProperty(name).orNull ?: providers.environmentVariable(name).orNull

val uploadStoreFile = signingValue("SHUMI_UPLOAD_STORE_FILE")

android {
    namespace = "il.shumi.camera"
    compileSdk = 36

    defaultConfig {
        applicationId = "il.shumi.camera"
        minSdk = 23
        targetSdk = 36
        versionCode = 6
        versionName = "1.5"
    }

    signingConfigs {
        create("upload") {
            if (uploadStoreFile != null) {
                storeFile = file(uploadStoreFile)
                storePassword = signingValue("SHUMI_UPLOAD_STORE_PASSWORD")
                keyAlias = signingValue("SHUMI_UPLOAD_KEY_ALIAS") ?: "upload"
                keyPassword = signingValue("SHUMI_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            // No shrinking: the page talks to MainActivity through a JavaScript interface
            isMinifyEnabled = false
            if (uploadStoreFile != null) {
                signingConfig = signingConfigs.getByName("upload")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.core:core:1.16.0")
    implementation("com.google.android.play:app-update:2.1.0")
    // app-update pulls in an old Fragment library; the Activity Result API needs 1.3.0 or newer
    implementation("androidx.fragment:fragment:1.8.6")
}
