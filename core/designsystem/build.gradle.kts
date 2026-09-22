import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "click.erikaalk.cadence.core.designsystem"
    compileSdk = 36

    defaultConfig { minSdk = 26 }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core:model"))

    implementation(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.ui.graphics)
    api(libs.compose.foundation)
    api(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    // 只为了 BackHandler：短决定弹窗画在主 Composition 里（不新开系统窗口，
    // 否则取不到后方画面、整页虚化就做不出来），系统返回键得自己接。
    implementation(libs.androidx.activity.compose)

    // 悬浮条底下的真背景模糊。全局 4.6 明确不许手写 GraphicsLayer 采样，
    // 只从这一处进来，haze 的类型不出 CadenceMaterial.kt。
    implementation(libs.haze)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
