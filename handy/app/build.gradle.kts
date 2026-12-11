import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Jede Version aus GitHub bekommt eine höhere Nummer, damit Android sie als Update annimmt
val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
// Fester Schlüssel aus dem GitHub-Secret (derselbe wie bei der Uhr-App). Fehlt er, entsteht nur ein Testbau.
val keystore = rootProject.file("signing.jks")

android {
    namespace = "de.fabio.laufband"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.fabio.laufband"
        minSdk = 31
        targetSdk = 35
        versionCode = run
        versionName = "1.$run"
    }

    signingConfigs {
        create("release") {
            if (keystore.exists()) {
                storeFile = keystore
                storeType = "pkcs12"
                storePassword = "hg6puls"
                keyAlias = "hg6puls"
                keyPassword = "hg6puls"
            }
        }
    }

    buildTypes {
        release {
            // R8 macht Compose spürbar flüssiger
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore.exists()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Trainings nach Health Connect schreiben (von dort übernimmt sie Samsung Health)
    implementation("androidx.health.connect:connect-client:1.1.0")

    testImplementation("junit:junit:4.13.2")
}
