pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // 云端备份使用的 WebDAV 库 dav4jvm 只发布在 JitPack
        maven("https://jitpack.io") { content { includeGroup("com.github.bitfireAT") } }
    }
}

rootProject.name = "Cadence"

// 设计库：界面的唯一设计来源（全局 DESIGN.md 第 1 章），按 group:name 替换成它的本地模块。
// 它和 Cadence 并排放在 code/ 下；worktree 在 .claude/worktrees/<名字>/ 里，所以往上找到有它的那一层。
val designKit = providers.environmentVariable("COLOROS_UI_KIT_ANDROID_DIR")
    .map { rootDir.resolve(it) }
    .orNull
    ?: generateSequence(rootDir) { it.parentFile }.map { it.resolve("coloros-ui-kit/android") }.firstOrNull { it.isDirectory }
    ?: error("找不到设计库 coloros-ui-kit，它要和 Cadence 并排放在 code/ 下")
includeBuild(designKit)

include(":app")
include(":cloud-backup")
include(":core:model")
include(":core:domain")
include(":core:data")
include(":core:designsystem")
include(":provider:api")
include(":provider:lzu")
