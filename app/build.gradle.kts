plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.annru.busbridge"
    compileSdk {
        version = release(37)
    }

    signingConfigs {
        create("release") {
            storeFile = file("E:\\myProject\\sign\\sign\\annnru.jks")
            storePassword = "123456"
            keyAlias = "annnru"
            keyPassword = "123456"
        }
    }

    defaultConfig {
        applicationId = "com.annru.busbridge"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    installation {
        installOptions.addAll(listOf("--user", "0"))
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
}
