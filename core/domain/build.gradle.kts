import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core:model"))
    // 情侣课表要读写轻屿课表的 .mikcb（就是 JSON）。org.json 是 Android 的，
    // 这里是纯 JVM 模块，用 kotlinx 的，单测才跑得起来。不需要 serialization 插件——
    // 只用 JsonElement / buildJsonObject，没有 @Serializable 类。
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
