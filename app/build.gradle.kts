import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionProps = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }

android {
    namespace = "dev.frostline"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.unpiloted0852.frostline"
        minSdk = 29
        targetSdk = 36
        // 1.2.3 -> 10203, so every release installs over the last.
        val name = versionProps.getProperty("VERSION_NAME")
        versionCode = name.split('.').map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }
        versionName = name
        // Where the in-app updater looks for new releases.
        buildConfigField("String", "UPDATE_REPO", "\"Unpiloted0852/Frostline\"")
        // 64-bit only (every phone that runs Android 10+ in practice); halves the OCR library's size.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // Release key lives outside the repo (see ~/.gradle/gradle.properties). Every release must be
    // signed with the same key or Android refuses to install it as an update.
    signingConfigs {
        create("release") {
            val storeFilePath = providers.gradleProperty("FROSTLINE_STORE_FILE").orNull
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = providers.gradleProperty("FROSTLINE_STORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("FROSTLINE_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("FROSTLINE_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
            if (providers.gradleProperty("FROSTLINE_STORE_FILE").isPresent) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    packaging {
        resources.excludes += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("androidx.compose:compose-bom:2025.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Fetches a new CENOR edition in the background, on Wi-Fi.
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    // Reads chart text and writes the annotated PDF (Android port of Apache PDFBox).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // On-device OCR for charts whose lettering is drawn as outlines (no text layer). Bundled model:
    // works offline, no Google Play services needed.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}
