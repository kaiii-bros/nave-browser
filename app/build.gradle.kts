plugins { id("com.android.application") }

// Signing values come from the environment so no secret is ever committed.
val keystore: String? = System.getenv("NAVE_KEYSTORE")

android {
    namespace = "com.nave.browser"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.nave.browser"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("NAVE_STORE_PASSWORD")
            keyAlias = System.getenv("NAVE_KEY_ALIAS")
            keyPassword = System.getenv("NAVE_KEY_PASSWORD")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies { implementation("androidx.webkit:webkit:1.18.0") }
