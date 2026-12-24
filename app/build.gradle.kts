plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hk9.watch"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hk9.watch"
        minSdk = 26
        targetSdk = 35
        // Cloud builds number themselves (100 + build number) so every build is a newer version.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        val base = (project.findProperty("appVersion") as String?) ?: "2.5"
        versionCode = if (run != null) 100 + run else 8
        versionName = if (run != null) "$base.$run" else base
    }

    // The permanent signing key lives only in GitHub's encrypted secrets, never in the code.
    val ks = System.getenv("HK9_KEYSTORE_FILE")
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("HK9_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("HK9_KEY_ALIAS")
            keyPassword = System.getenv("HK9_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ks != null) signingConfig = signingConfigs.getByName("release")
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
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Camera page (the watch's button takes the photo)
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")

    // Only for the tests (./gradlew testDebugUnitTest); not part of the app.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
