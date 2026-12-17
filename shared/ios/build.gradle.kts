import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    val xcframeworkName = "ListenTimeCore"
    val xcf = XCFramework(xcframeworkName)

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = xcframeworkName
            isStatic = true
            export(project(":core:model"))
            export(project(":core:account"))
            export(project(":core:protocol"))
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            api(project(":core:account"))
            api(project(":core:protocol"))
            api(libs.kotlinx.coroutines.core)
        }
    }
}
