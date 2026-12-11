plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.padbridge"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.padbridge"
        minSdk = 28          // BluetoothHidDevice needs Android 9+
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key (committed on purpose) so every build can update the previous install.
    signingConfigs {
        create("fixed") {
            storeFile = file("padbridge.keystore")
            storePassword = "padbridge"
            keyAlias = "padbridge"
            keyPassword = "padbridge"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fixed") }
        getByName("release") { signingConfig = signingConfigs.getByName("fixed") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
