plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.glucowake"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.glucowake"
        minSdk = 31
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }

    // Release signing comes from environment variables (CI secrets) or ~/.gradle/gradle.properties.
    // Without them, release builds fall back to the debug key so anyone can build and install locally.
    val ksPath = System.getenv("GLUCOWAKE_KEYSTORE") ?: (project.findProperty("glucowake.keystore") as String?)
    signingConfigs {
        if (ksPath != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("GLUCOWAKE_KEYSTORE_PASSWORD") ?: project.findProperty("glucowake.keystorePassword") as String?
                keyAlias = System.getenv("GLUCOWAKE_KEY_ALIAS") ?: project.findProperty("glucowake.keyAlias") as String?
                keyPassword = System.getenv("GLUCOWAKE_KEY_PASSWORD") ?: project.findProperty("glucowake.keyPassword") as String?
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ksPath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
