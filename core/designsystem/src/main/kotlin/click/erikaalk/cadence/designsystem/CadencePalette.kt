package click.erikaalk.cadence.designsystem

/**
 * 全项目**唯一**允许写十六进制的地方（另一处是 `app/src/main/res/values/colors.xml 与 values-night/colors.xml`，
 * 那是 XML 读不到 Kotlin 常量时的镜像，改这里必须同时改那里）。
 *
 * 这些是**固化后的最终值**，来自 `~\.claude\DESIGN.md` 的 Cadence 标定色板。
 * 运行时不生成色板、不导入任何调色工具：算法是设计阶段的工具，不是运行时真理。
 *
 * 页面里要颜色一律从 [LocalCadenceColors] 取语义角色，不许自己 `Color(0xFF...)`。
 */
internal object CadencePalette {

    // ── Neutral ────────────────────────────────────────────────
    // Light 的层级靠接近白色的微小明度差建立；Dark 不是简单反色，
    // Surface 随层级略微提亮，Sunken 反而比 canvas 更深。

    object Light {
        const val CANVAS = 0xFFF9FAFD.toInt()
        const val SURFACE = 0xFFFEFEFF.toInt()
        const val SURFACE_ELEVATED = 0xFFFFFFFF.toInt()
        const val SURFACE_SUNKEN = 0xFFEFF1F5.toInt()

        const val TEXT_PRIMARY = 0xFF181A20.toInt()
        const val TEXT_SECONDARY = 0xFF4D5055.toInt()
        const val TEXT_TERTIARY = 0xFF707176.toInt()
        const val TEXT_DISABLED = 0xFF97989C.toInt()

        const val SEPARATOR_SUBTLE = 0xFFD6D7DB.toInt()
        const val SEPARATOR_STRONG = 0xFFB5B7BD.toInt()
        const val BORDER = 0xFFC5C7CD.toInt()

        const val FILL_CONTROL = 0xFFE9EBEF.toInt()
        const val FILL_HOVER = 0xFFDFE1E7.toInt()
        const val FILL_PRESSED = 0xFFD1D4DB.toInt()
    }

    object Dark {
        const val CANVAS = 0xFF0D0F15.toInt()
        const val SURFACE = 0xFF15171D.toInt()
        const val SURFACE_ELEVATED = 0xFF1E2026.toInt()
        const val SURFACE_SUNKEN = 0xFF07080C.toInt()

        const val TEXT_PRIMARY = 0xFFE9EBEF.toInt()
        const val TEXT_SECONDARY = 0xFFAFB1B6.toInt()
        const val TEXT_TERTIARY = 0xFF8A8C91.toInt()
        const val TEXT_DISABLED = 0xFF5C5D62.toInt()

        const val SEPARATOR_SUBTLE = 0xFF2B2E34.toInt()
        const val SEPARATOR_STRONG = 0xFF42454D.toInt()
        const val BORDER = 0xFF323338.toInt()

        const val FILL_CONTROL = 0xFF1F2128.toInt()
        const val FILL_HOVER = 0xFF2B2E35.toInt()
        const val FILL_PRESSED = 0xFF373A43.toInt()
    }

    // ── Accent：柔和长春花蓝 ────────────────────────────────────
    // Light 与 Dark 是两套映射，不共用 primary，也不是互相混白混黑得到的。
    // onAccent 两套都是深字：白字压在 #708BEA 上只有 3.20:1，不合格。

    object AccentLight {
        const val PRIMARY = 0xFF708BEA.toInt()
        const val HOVER = 0xFF6985E7.toInt()
        const val PRESSED = 0xFF627DDE.toInt()
        const val SUBTLE = 0xFFE8EEFF.toInt()
        const val SUBTLE_HOVER = 0xFFDAE4FF.toInt()
        const val TEXT = 0xFF3E54B1.toInt()
        const val BORDER = 0xFF778CCD.toInt()
        const val FOCUS = 0xFF647EE0.toInt()
        const val ON_ACCENT = 0xFF181A20.toInt()
    }

    object AccentDark {
        const val PRIMARY = 0xFF93ADFF.toInt()
        const val HOVER = 0xFFA4BBFF.toInt()
        const val PRESSED = 0xFF7E99F2.toInt()
        const val SUBTLE = 0xFF1E253D.toInt()
        const val SUBTLE_HOVER = 0xFF28314F.toInt()
        const val TEXT = 0xFFA4BBFF.toInt()
        const val BORDER = 0xFF5A699A.toInt()
        const val FOCUS = 0xFF93ADFF.toInt()
        const val ON_ACCENT = 0xFF181A20.toInt()
    }

    // ── Semantic：四个独立色族，不从品牌色推导 ──────────────────
    // 顺序：solid / subtle / text / border。onSolid 四族统一深字。

    const val ON_SOLID = 0xFF181A20.toInt()

    object SemanticLight {
        val SUCCESS = intArrayOf(0xFF519D55.toInt(), 0xFFE1F5E0.toInt(), 0xFF26652B.toInt(), 0xFF6A9C6B.toInt())
        val WARNING = intArrayOf(0xFFEBA941.toInt(), 0xFFFFEFDB.toInt(), 0xFF6E4108.toInt(), 0xFFB38644.toInt())
        val ERROR = intArrayOf(0xFFDE4E4B.toInt(), 0xFFFFE9E6.toInt(), 0xFF9E2225.toInt(), 0xFFCD7670.toInt())
        val INFO = intArrayOf(0xFF3B93D5.toInt(), 0xFFE1F1FF.toInt(), 0xFF005C94.toInt(), 0xFF5E95C3.toInt())
    }

    object SemanticDark {
        val SUCCESS = intArrayOf(0xFF78BF7B.toInt(), 0xFF1A2C1A.toInt(), 0xFF92CC93.toInt(), 0xFF577D58.toInt())
        val WARNING = intArrayOf(0xFFF0BA59.toInt(), 0xFF342611.toInt(), 0xFFF0C374.toInt(), 0xFF967342.toInt())
        val ERROR = intArrayOf(0xFFF97770.toInt(), 0xFF3A1D1B.toInt(), 0xFFFF958D.toInt(), 0xFFAE615C.toInt())
        val INFO = intArrayOf(0xFF72B8F2.toInt(), 0xFF152839.toInt(), 0xFF86C5FA.toInt(), 0xFF50799B.toInt())
    }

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
