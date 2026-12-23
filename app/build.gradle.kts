import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.marckuku.listentime"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "io.github.marckuku.listentime"
        minSdk = 26
        targetSdk = 36
        versionCode = 20
        versionName = "0.3.1"
    }

    androidResources {
        generateLocaleConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The release key lives outside the repository: keystore.properties on a developer machine, or the KEYSTORE_FILE and
    // related variables in CI. Without either, assembleRelease still builds, but the APK is unsigned and cannot be installed.
    val keyFile = rootProject.file("keystore.properties")
    val keyProperties = Properties().apply { if (keyFile.exists()) keyFile.inputStream().use { load(it) } }
    fun releaseKey(property: String, variable: String): String? = keyProperties.getProperty(property) ?: System.getenv(variable)
    signingConfigs {
        val store = releaseKey("storeFile", "KEYSTORE_FILE")
        if (store != null) create("release") {
            storeFile = rootProject.file(store)
            storePassword = releaseKey("storePassword", "STORE_PASSWORD")
            keyAlias = releaseKey("keyAlias", "KEY_ALIAS")
            keyPassword = releaseKey("keyPassword", "KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            ndk {
                // Target 64-bit Android phones only; drops legacy 32-bit and emulator native libs.
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE.md",
            )
        }
        jniLibs {
            // Compress native libs in the APK and drop C/C++ FFI libs unused by Kotlin JNI.
            useLegacyPackaging = true
            excludes += setOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so",
            )
        }
    }

    lint {
        abortOnError = true
        checkDependencies = true
        error += setOf("MissingTranslation", "ExtraTranslation")
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:account"))
    implementation(project(":core:data"))
    implementation(project(":core:protocol"))
    implementation(project(":core:media"))
    implementation(project(":core:download"))
    implementation(project(":core:plugin"))
    implementation(project(":core:ai"))
    implementation(project(":core:speech"))
    implementation(project(":core:book"))
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.okhttp)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.material3.adaptive)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.webkit)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    debugImplementation(libs.compose.ui.tooling)
}
