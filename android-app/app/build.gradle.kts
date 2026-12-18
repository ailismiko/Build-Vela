plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.openclashband"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.openclashband"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.2.0"
    }

    signingConfigs {
        create("unified") {
            storeFile = file("../../sign/release/unified.p12")
            storeType = "PKCS12"
            storePassword = "123456"
            keyAlias = "openclashband"
            keyPassword = "123456"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("unified")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("unified")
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
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
}
