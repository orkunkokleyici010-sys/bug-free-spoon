import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Fixed signing key: every build (GitHub Actions or local) gets the same signature,
// so a new APK can update the installed app instead of failing with a signature error.
// The key is stored as text (goalanthem-keystore.b64) and decoded at build time.
val signingKeystore = layout.buildDirectory.file("signing/goalanthem.p12").get().asFile
signingKeystore.parentFile.mkdirs()
signingKeystore.writeBytes(
    Base64.getMimeDecoder().decode(file("goalanthem-keystore.b64").readText().trim())
)

android {
    namespace = "com.goalanthem"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.goalanthem"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("goalanthem") {
            storeFile = signingKeystore
            storePassword = "goalanthem"
            keyAlias = "goalanthem"
            keyPassword = "goalanthem"
            storeType = "pkcs12"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("goalanthem")
        }
        release {
            signingConfig = signingConfigs.getByName("goalanthem")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

dependencies {
    // Bundled Latin OCR model: does not need to download the OCR model at first run.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}
