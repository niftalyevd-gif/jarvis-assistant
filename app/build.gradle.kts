plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.user.jarvis"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.user.jarvis"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"

        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    buildFeatures {
        viewBinding = true
    }

    // ИСПРАВЛЕННЫЙ БЛОК: используем packagingOptions вместо packaging
    packagingOptions {
        jniLibs {
            pickFirsts.add("lib/arm64-v8a/libonnxruntime.so")
        }
    }
}

dependencies {
    // ... твои зависимости ...
}
