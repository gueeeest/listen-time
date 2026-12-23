plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.marckuku.listentime.core.book"
    compileSdk { version = release(37) }
    defaultConfig {
        minSdk = 26
        consumerProguardFiles += file("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:rhino"))
    api(project(":core:ai"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.jsoup.xpath)
    implementation(libs.json.path)
    implementation(libs.hutool.crypto)
}
