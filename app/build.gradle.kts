plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Build di host ARM64 (mis. Raspberry Pi 5): aapt2 arm64 lokal belum bisa membaca android.jar API 35,
// jadi compileSdk diturunkan ke 34 hanya untuk host tersebut. CI (x86_64) tetap memakai API 35.
val isArm64Host = System.getProperty("os.arch") in setOf("aarch64", "arm64")

val ciBuildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

// Kunci rilis WAJIB dari environment (secret CI / mesin lokal). Kunci debug ada di repo publik,
// jadi APK rilis hanya boleh memakainya bila diizinkan eksplisit: -Pnexsora.allowDebugSigning
val allowDebugSigning = providers.gradleProperty("nexsora.allowDebugSigning").isPresent
val releaseKeystore: String? = System.getenv("ANDROID_KEYSTORE_PATH")?.takeIf { file(it).exists() }

android {
    namespace = "id.nexsora"
    compileSdk = if (isArm64Host) 34 else 35

    defaultConfig {
        applicationId = "id.nexsora.app"
        minSdk = 26
        targetSdk = 35
        versionCode = ciBuildNumber
        versionName = "0.1.$ciBuildNumber"
    }

    signingConfigs {
        // Kunci debug publik (ada di repo) agar APK debug dari CI bisa dipasang menimpa versi sebelumnya.
        // JANGAN dipakai untuk APK rilis yang dibagikan.
        getByName("debug") {
            storeFile = rootProject.file("signing/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "nexsora"
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                releaseKeystore != null -> signingConfigs.getByName("release")
                allowDebugSigning -> signingConfigs.getByName("debug")
                else -> null
            }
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
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            // Integration test AI lokal hanya berjalan bila diberi server llama.cpp:
            // ./gradlew testDebugUnitTest -Pnexsora.llamaUrl=http://127.0.0.1:8080 -Pnexsora.llamaModel=<id>
            it.systemProperty("nexsora.llamaUrl", providers.gradleProperty("nexsora.llamaUrl").getOrElse(""))
            it.systemProperty("nexsora.llamaModel", providers.gradleProperty("nexsora.llamaModel").getOrElse(""))
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

if (isArm64Host) {
    // Library androidx terbaru meminta compileSdk 35; di host ARM64 (API 34) cek ini dilewati.
    tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach { enabled = false }
}

// Gagal di awal (sebelum kompilasi) bila APK rilis diminta tanpa kunci rilis.
gradle.taskGraph.whenReady {
    val wantsRelease = allTasks.any { it.project == project && it.name.matches(Regex("(assemble|bundle|package)Release")) }
    if (wantsRelease && releaseKeystore == null && !allowDebugSigning) {
        throw GradleException(
            "Kunci rilis tidak ditemukan. Set ANDROID_KEYSTORE_PATH/ANDROID_KEYSTORE_PASSWORD (lihat README), " +
                "atau untuk uji lokal tambahkan -Pnexsora.allowDebugSigning."
        )
    }
}
