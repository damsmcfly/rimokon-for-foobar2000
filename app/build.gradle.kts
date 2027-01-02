plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.rimokon"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.rimokon"
        minSdk = 26
        targetSdk = 35
        versionCode = 73
        versionName = "1.3"
    }

    signingConfigs {
        // Shared debug key, for everybody who builds the app without the private one
        getByName("debug") { storeFile = file("debug.keystore") }
        // The private key is only known to GitHub Actions
        System.getenv("RELEASE_KEYSTORE_FILE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") { signingConfig = signingConfigs.findByName("release") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // The app itself has no dependencies
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
