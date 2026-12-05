import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

fun propOrDefault(key: String, fallback: String): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: fallback).replace("\"", "\\\"")

fun secretProp(key: String): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: "").replace("\"", "\\\"")

android {
    namespace = "com.flightlogger.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.flightlogger.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.0.10"

        buildConfigField(
            "String",
            "DEFAULT_GEMINI_MODEL",
            "\"${propOrDefault("GEMINI_MODEL", "gemini-4-hydrogen")}\""
        )
        buildConfigField(
            "String",
            "DEFAULT_DECEA_API_KEY",
            "\"${secretProp("DECEA_API_KEY")}\""
        )
        buildConfigField(
            "String",
            "DEFAULT_DECEA_API_PASS",
            "\"${secretProp("DECEA_API_PASS")}\""
        )
    }

    signingConfigs {
        val storeFilePath = localProps.getProperty("RELEASE_STORE_FILE")
        if (!storeFilePath.isNullOrBlank()) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = localProps.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProps.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProps.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            val relSigning = signingConfigs.findByName("release")
            if (relSigning != null) {
                signingConfig = relSigning
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.documentfile)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.play.services.auth)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
