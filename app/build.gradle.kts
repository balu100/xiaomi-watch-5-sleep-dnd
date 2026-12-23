plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lindepuu.mibridge"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Preserve the diagnostic package across build variants; never replace upstream.
        applicationId = "com.lindepuu.mibridge.sleepdnd"
        minSdk = 30
        targetSdk = 37
        versionCode = 11
        versionName = "0.1.1-ultimate-alpha.3"
    }

    buildTypes {
        debug {
            // Debug variant includes the optional WHS diagnostic probe.
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    useLibrary("wear-sdk")
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.ui)
    implementation(libs.ui.graphics)
    implementation(libs.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.complications.data.source)
    implementation(libs.play.services.wearable)
    debugImplementation(libs.ui.tooling)
    debugImplementation("androidx.health:health-services-client:1.1.0")
}
