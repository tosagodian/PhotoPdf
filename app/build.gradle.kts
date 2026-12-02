plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.photopdf"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.photopdf"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
        ndk {
            abiFilters.add("arm64-v8a")   // 요즘 휴대폰(64비트)용만 넣어 앱 크기를 줄임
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
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")   // 곡면 보정 AI 실행기
}
