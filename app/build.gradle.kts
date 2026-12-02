plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.traco"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.traco"
        minSdk = 29 // camada frontal de baixa latência (androidx.graphics) exige Android 10+
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-fase1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Assinado com a chave de debug só para facilitar a instalação manual.
            // Para publicar, configure uma chave própria (ver README).
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Renderização em camada frontal (front buffer) para baixa latência da tinta
    implementation("androidx.graphics:graphics-core:1.0.2")
    // Previsão de movimento da caneta
    implementation("androidx.input:input-motionprediction:1.0.0-beta05")

    testImplementation("junit:junit:4.13.2")
}
