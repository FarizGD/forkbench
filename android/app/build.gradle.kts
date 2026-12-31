plugins {
    id("com.android.application")
}

// CI passes -PbuildNumber=<run number> -PbuildAttempt=<run attempt>. Local builds are 0.
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 0
val buildAttempt = (project.findProperty("buildAttempt") as String?)?.toIntOrNull() ?: 0

android {
    namespace = "com.forkbench.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.forkbench.app"
        minSdk = 24
        targetSdk = 35
        versionCode = if (buildNumber > 0) buildNumber * 100 + buildAttempt else 1
        versionName = if (buildNumber > 0) "5.2.4 build-$buildNumber-$buildAttempt" else "5.2.4 dev"
        buildConfigField("int", "BUILD_NUMBER", "$buildNumber")
        buildConfigField("int", "BUILD_ATTEMPT", "$buildAttempt")
    }

    buildFeatures {
        buildConfig = true
    }

    // One fixed key for all builds, so every new APK installs over the old one.
    signingConfigs {
        create("forkbench") {
            storeFile = rootProject.file("keystore/forkbench.jks")
            storePassword = "forkbench"
            keyAlias = "forkbench"
            keyPassword = "forkbench"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("forkbench")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("forkbench")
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
