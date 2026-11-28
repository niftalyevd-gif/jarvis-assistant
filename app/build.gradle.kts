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

    // ИСПРАВЛЕННЫЙ БЛОК: используем exclude, чтобы убрать дубликат из Sherpa
    packagingOptions {
        jniLibs {
            excludes += "lib/arm64-v8a/libonnxruntime.so"
            // Если ошибка повторится для arm64, раскомментируй строку ниже:
            // excludes += "lib/armeabi-v7a/libonnxruntime.so"
        }
    }
}

dependencies {
    // === ТВОИ ОРИГИНАЛЬНЫЕ ЗАВИСИМОСТИ (ВОЗВРАЩЕНЫ) ===
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.activity:activity-ktx:1.9.0")

    implementation("com.google.mediapipe:tasks-genai:0.10.27")
    implementation(files("libs/sherpa-onnx.aar"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    
    implementation("org.json:json:20240303")

    // === ДОБАВЛЕНО ДЛЯ WAKE WORD ===
    implementation("xyz.rementia:openwakeword:0.1.5")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")
}
