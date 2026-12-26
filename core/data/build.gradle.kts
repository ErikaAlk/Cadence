plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "click.erikaalk.cadence.core.data"
    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Robolectric 起 SDK 36 的应用环境时要反射 JDK 内部的 SharedSecrets，JDK 17 起默认不导出
tasks.withType<Test>().configureEach {
    jvmArgs("--add-exports", "java.base/jdk.internal.access=ALL-UNNAMED")
}

dependencies {
    api(project(":core:model"))
    api(project(":core:domain"))
    api(project(":provider:api"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    // 情侣课表的 WebDAV。HttpURLConnection 不认 MKCOL / PROPFIND，只能用 OkHttp。
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
