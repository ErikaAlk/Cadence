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
    }
}

rootProject.name = "Cadence"
includeBuild(generateSequence(rootDir) { it.parentFile }.map { it.resolve("app-cloud-backup/android") }.first { it.isDirectory }) { name = "app-cloud-backup" }

// 设计库：界面的唯一设计来源（全局 DESIGN.md 第 1 章），按 group:name 替换成它的本地模块。
// 它和 Cadence 并排放在 code/ 下；worktree 在 .claude/worktrees/<名字>/ 里，所以往上找到有它的那一层。
val designKit = generateSequence(rootDir) { it.parentFile }
    .map { it.resolveSibling("coloros-ui-kit/android") }
    .firstOrNull { it.isDirectory }
    ?: error("找不到设计库 coloros-ui-kit：它要和 Cadence 并排放在 code/ 下")
includeBuild(designKit)

include(":app")
include(":core:model")
include(":core:domain")
include(":core:data")
include(":core:designsystem")
include(":provider:api")
include(":provider:lzu")
