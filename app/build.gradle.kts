plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.questvr"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.questvr"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.0.1"
        // O cliente ALVR é compilado só para 64 bits.
        // -PtestAbi=x86_64 gera o APK do teste em emulador.
        ndk { abiFilters += (project.findProperty("testAbi") as String?) ?: "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" }
    }
    // Sem SONAME, o Gradle não empacota a biblioteca do ALVR sozinho.
    sourceSets["main"].jniLibs.srcDir("alvr")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
