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
val workspace = generateSequence(rootDir) { it.parentFile }
    .first { it.resolve("app-cloud-backup/android").isDirectory }
includeBuild(workspace.resolve("app-cloud-backup/android")) { name = "app-cloud-backup" }

// 设计库：界面的唯一设计来源（全局 DESIGN.md 第 1 章），按 group:name 替换成它的本地模块。
// 它和 Cadence 并排放在 code/ 下；worktree 在 .claude/worktrees/<名字>/ 里，所以往上找到有它的那一层。
val designKit = providers.environmentVariable("COLOROS_UI_KIT_ANDROID_DIR")
    .map { workspace.resolve("app-cloud-backup/android").resolve(it) }
    .getOrElse(workspace.resolve("coloros-ui-kit/android"))
check(designKit.isDirectory) { "找不到设计库 coloros-ui-kit，请检查设计库与云端备份库的位置" }
includeBuild(designKit)

include(":app")
include(":core:model")
include(":core:domain")
include(":core:data")
include(":core:designsystem")
include(":provider:api")
include(":provider:lzu")
