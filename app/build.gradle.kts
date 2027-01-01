plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvcontrol"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tvcontrol"
        minSdk = 24
        targetSdk = 34
        versionCode = 22
        versionName = "2.11"
        // filled in by the GitHub Actions build; used by the in-app updater
        buildConfigField("String", "UPDATE_REPO", "\"" + (System.getenv("GITHUB_REPOSITORY") ?: "") + "\"")
        buildConfigField("int", "BUILD_NUM", (System.getenv("GITHUB_RUN_NUMBER") ?: "0"))
    }

    buildFeatures {
        buildConfig = true
    }

    // Fixed signing key: every build is signed the same way, so new versions
    // install over the old one and keep your settings. Never change this key.
    val keystoreFile = file("tvcontrol.keystore")
    if (keystoreFile.exists()) {
        signingConfigs {
            create("tvcontrol") {
                storeFile = keystoreFile
                storePassword = "android"
                keyAlias = "tvcontrol"
                keyPassword = "android"
            }
        }
        buildTypes {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("tvcontrol")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.android.tools.build:apksig:8.2.1")
}
