import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            optIn.addAll(
                "androidx.compose.ui.ExperimentalComposeUiApi",
                "androidx.compose.foundation.ExperimentalFoundationApi",
                "kotlinx.coroutines.ExperimentalCoroutinesApi",
            )
        }
    }

    // miuix 0.8.8 提供 iosArm64 / iosSimulatorArm64，未提供 iosX64
    listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.ui)
            implementation(compose.material3)
            implementation("org.jetbrains.compose.ui:ui-backhandler:1.10.3")

            implementation("top.yukonga.miuix.kmp:miuix:0.8.8")
            implementation("top.yukonga.miuix.kmp:miuix-icons:0.8.8")
            implementation("dev.chrisbanes.haze:haze:1.7.2")

            implementation("io.ktor:ktor-client-core:3.4.5")
            implementation("com.squareup.okio:okio:3.16.4")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("org.jetbrains.kotlinx:atomicfu:0.33.0")
        }

        androidMain.dependencies {
            implementation("io.ktor:ktor-client-cio:3.4.5")
            implementation("com.squareup.okhttp3:okhttp:4.12.0")
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
            implementation("androidx.activity:activity-compose:1.12.4")
            val hevAar = file("libs/hev-socks5-tunnel.aar")
            if (hevAar.exists()) {
                implementation(files(hevAar))
            }
        }

        iosMain.dependencies {
            implementation("io.ktor:ktor-client-darwin:3.4.5")
        }
    }
}

android {
    namespace = "com.netbox.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.netbox.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 20
        versionName = "2.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("aospTest") {
            storeFile = file("signing/aosp-testkey.jks")
            storePassword = "android"
            keyAlias = "testkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("aospTest")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("aospTest")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
