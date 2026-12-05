import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.louis1618.nosoundcamera"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.louis1618.nosoundcamera"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so CI produces an installable release APK.
            // Replace with your own signing config before distributing.
            signingConfig = signingConfigs.getByName("debug")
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

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    testOptions {
        unitTests.all { it.maxHeapSize = "2g" }
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.camera.camera2.interop.ExperimentalCamera2Interop",
            "androidx.camera.core.ExperimentalGetImage",
        )
    }
}

dependencies {
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    implementation(platform("androidx.compose:compose-bom:2026.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Person segmentation for Portrait mode (on-device, bundled model).
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    // On-device text recognition (Korean + Latin) for Live Text and searchable scanned PDFs; the model comes from Play services.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.2")
    // QR and barcode reading in the viewfinder (model from Play services).
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    // ModuleInstallClient: fetch the models above at first launch.
    implementation("com.google.android.gms:play-services-base:18.11.1")
    // Liquid Glass style backdrop (blur, refraction, highlight) for Compose.
    implementation("io.github.kyant0:backdrop:1.0.6")

    // Photos: image loading (MediaStore thumbnails, video frames), zoom with sub-sampling,
    // flick-to-dismiss, and video playback.
    val coil = "3.4.0"
    implementation("io.coil-kt.coil3:coil-compose:$coil")
    implementation("io.coil-kt.coil3:coil-video:$coil")
    val telephoto = "0.19.0"
    implementation("me.saket.telephoto:zoomable-image-coil3:$telephoto")
    implementation("me.saket.telephoto:flick:$telephoto")
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")

    testImplementation("junit:junit:4.13.2")
}
