plugins {
    id("com.android.application")
}

android {
    namespace = "com.forkbench.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.forkbench.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "5.2.4"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
}
