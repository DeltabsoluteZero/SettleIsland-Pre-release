plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val runNum = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.settle.island"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.settle.island"
        minSdk = 26
        targetSdk = 34
        versionCode = 10 + runNum
        versionName = "3.0.$runNum"
    }

    signingConfigs {
        create("release") {
            val ks = file("signing.p12")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "settleisland"
                keyAlias = "settleisland"
                keyPassword = "settleisland"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (file("signing.p12").exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (file("signing.p12").exists()) {
                signingConfig = signingConfigs.getByName("release")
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
    buildFeatures {
        compose = false
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.core:core-ktx:1.13.1")
}
