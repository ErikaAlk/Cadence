package click.erikaalk.cadence.designsystem

/**
 * 全项目**唯一**允许写十六进制的地方，**而且只剩课程色板**——那是内容色，不是界面色。
 * 中性色、主题色、错误色一律来自设计库 coloros-ui-kit 的 token（见 [CadenceColors]），
 * 不许在这里再写一份，`CourseColorContrastTest` 钉着。
 *
 * 另一处十六进制是 `app/src/main/res/values*` 下的颜色资源：XML 读不到 Kotlin 常量时的镜像
 * （窗口底色、小组件强调色），它们镜像的是设计库的 token，改一处要改两处。
 */
internal object CadencePalette {

    /**
     * 课程色板。11 色，**不含红**（红留给 error），也避开强调色的色相。
     *
     * 顺序即 `colorIndex` 且已经落库，**永远不许重排**——重排会让所有已有课程换色。
     * 色相家族（橙 黄 绿 薄荷 青碧 天青 蓝 靛 紫 粉 褐）同样固定，
     * 换色板只换同一家族里的具体色值，用户看到的颜色名字不变。
     *
     * 生成口径：OKLCH 低 Chroma（0.045–0.115），Light 与 Dark 分开映射。
     * 橙 / 黄 / 褐 单独给 Lightness，统一明度会把它们变成焦橙、芥末黄和浅橙。
     * 每一格上的文字由 [click.erikaalk.cadence.model.ColorContrast] 在黑白里实测挑选，
     * 最低 4.5:1。
     *
     * 课程块是全 App 面积最大的填充，这一片必须比主题色弱，否则「每屏只点一处主题色」
     * 就被满屏的课程块淹掉了。要动它先跑 `CourseColorContrastTest`。
     */
    val COURSE_LIGHT = intArrayOf(
        0xFFECA667.toInt(), // 0 橙
        0xFFECCF75.toInt(), // 1 黄
        0xFF83C084.toInt(), // 2 绿
        0xFF79CAAF.toInt(), // 3 薄荷
        0xFF64BCBC.toInt(), // 4 青碧
        0xFF68B6DD.toInt(), // 5 天青
        0xFF6AA2E1.toInt(), // 6 蓝
        0xFF958ED6.toInt(), // 7 靛
        0xFFBA89C9.toInt(), // 8 紫
        0xFFDD8FB4.toInt(), // 9 粉
        0xFF8C715D.toInt(), // 10 褐
    )

    val COURSE_DARK = intArrayOf(
        0xFFD4955D.toInt(),
        0xFFD6BC6B.toInt(),
        0xFF78AE7A.toInt(),
        0xFF6BB69C.toInt(),
        0xFF59ABAB.toInt(),
        0xFF5DA5CA.toInt(),
        0xFF6396CE.toInt(),
        0xFF8982C6.toInt(),
        0xFFAC7EBA.toInt(),
        0xFFC883A4.toInt(),
        0xFF896E5B.toInt(),
    )

    val COURSE_NAMES = listOf(
        "橙", "黄", "绿", "薄荷", "青碧", "天青", "蓝", "靛", "紫", "粉", "褐",
    )
}
