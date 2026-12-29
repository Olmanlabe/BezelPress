plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bezelpress.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bezelpress.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "2.4.0"
    }

    signingConfigs {
        create("release") {
            val keystoreFile = file("bezelpress-release.jks")
            if (keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = "bezelpress_keystore_pass"
                keyAlias = "bezelpress"
                keyPassword = "bezelpress_keystore_pass"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val keystoreFile = file("bezelpress-release.jks")
            signingConfig = if (keystoreFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.4")
    implementation("com.google.android.material:material:1.12.0")
}
