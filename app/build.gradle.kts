plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Optional real release key, supplied by CI from GitHub secrets. Never stored in the repo.
val releaseKeystorePath: String? = System.getenv("SOLIS_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.solis.remote"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.solis.remote"
        minSdk = 26
        // Redmi 10 runs Android 13 (API 33). Targeting 34 keeps today's behaviour without the
        // Android 16 local-network permission changes.
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        // Fixed development key, committed on purpose (it protects nothing secret): every CI
        // build has the same signature, so a newer APK installs over an older one and keeps
        // your pairing.
        create("solisDev") {
            storeFile = file("solis-remote-dev.keystore")
            storePassword = "solisremotedev"
            keyAlias = "solisremotedev"
            keyPassword = "solisremotedev"
        }
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("SOLIS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SOLIS_KEY_ALIAS")
                keyPassword = System.getenv("SOLIS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("solisDev")
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName(if (releaseKeystorePath != null) "release" else "solisDev")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        textReport = true
        textOutput = file("build/reports/lint-results.txt")
        abortOnError = false
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/*.version"
            excludes += "/kotlin/**"
            excludes += "DebugProbesKt.bin"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)

    testImplementation(libs.junit)
}
