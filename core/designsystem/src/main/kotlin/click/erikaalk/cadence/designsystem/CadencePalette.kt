package click.erikaalk.cadence.designsystem

/**
 * 全项目**唯一**允许写十六进制的地方（另一处是 `app/src/main/res/values/colors.xml 与 values-night/colors.xml`，
 * 那是 XML 读不到 Kotlin 常量时的镜像，改这里必须同时改那里）。
 *
 * 这些是**固化后的最终值**，来自 `~\.claude\DESIGN.md` 的 Cadence 标定色板。
 * 运行时不生成色板、不导入任何调色工具：算法是设计阶段的工具，不是运行时真理。
 *
 * 当前方向是**鲜亮档**：长春花蓝的 Chroma 明显高于柔和档，Neutral 压到接近纯灰
 * （OKLCH Chroma 0.004）不抢色，Dark 的 canvas 压到近黑。三件事是配套的——
 * 只有灰真的是灰、底真的够深，高 Chroma 的 Accent 才不显脏。想调其中一样，三样一起重标。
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
        const val SURFACE_SUNKEN = 0xFFEFF0F3.toInt()

        const val TEXT_PRIMARY = 0xFF19191B.toInt()
        const val TEXT_SECONDARY = 0xFF4F5052.toInt()
        const val TEXT_TERTIARY = 0xFF6A6A6D.toInt()
        const val TEXT_DISABLED = 0xFF97989B.toInt()

        /** 深色底上的文字。不复用另一套主题的 text.primary，那是两个角色。 */
        const val TEXT_INVERSE = 0xFFF6F7FA.toInt()

        const val SEPARATOR_SUBTLE = 0xFFD6D7DA.toInt()
        const val SEPARATOR_STRONG = 0xFFB6B7BB.toInt()

        /** 控件边界。对文字承载面全部 ≥3:1，不是"看得见就行"的浅灰。 */
        const val BORDER = 0xFF858689.toInt()

        /** 模态遮罩：`rgba(25, 25, 27, .34)`。 */
        const val SCRIM = 0xFF19191B.toInt()
        const val SCRIM_ALPHA = 0.34f

        const val FILL_CONTROL = 0xFFEAEBEE.toInt()
        const val FILL_HOVER = 0xFFE0E1E4.toInt()
        const val FILL_PRESSED = 0xFFD3D4D8.toInt()
    }

    object Dark {
        const val CANVAS = 0xFF08080A.toInt()
        const val SURFACE = 0xFF101012.toInt()
        const val SURFACE_ELEVATED = 0xFF1A1A1C.toInt()
        const val SURFACE_SUNKEN = 0xFF020203.toInt()

        const val TEXT_PRIMARY = 0xFFECEDEF.toInt()
        const val TEXT_SECONDARY = 0xFFB1B2B5.toInt()
        const val TEXT_TERTIARY = 0xFF898A8C.toInt()
        const val TEXT_DISABLED = 0xFF5D5D60.toInt()

        const val TEXT_INVERSE = 0xFF121315.toInt()

        const val SEPARATOR_SUBTLE = 0xFF2A2B2D.toInt()
        const val SEPARATOR_STRONG = 0xFF434446.toInt()

        const val BORDER = 0xFF686A6D.toInt()

        /** 模态遮罩：`rgba(0, 0, 0, .64)`。深色下要压得更狠才盖得住。 */
        const val SCRIM = 0xFF000000.toInt()
        const val SCRIM_ALPHA = 0.64f

        const val FILL_CONTROL = 0xFF1D1E20.toInt()
        const val FILL_HOVER = 0xFF292A2C.toInt()
        const val FILL_PRESSED = 0xFF363739.toInt()
    }

    // ── Accent：长春花蓝（鲜亮档）────────────────────────────────
    // Light 与 Dark 是两套映射，不共用 primary，也不是互相混白混黑得到的。
    // onAccent 逐套按实际背景算：浅色三态够深，白字 4.60:1（primary，最紧的一档）；
    // 深色 primary 很亮，白字只有 2.36:1，只有墨字（7.43:1）达标。
    // 别为了"表格整齐"统一成一个值。

    object AccentLight {
        const val PRIMARY = 0xFF5569E7.toInt()
        const val HOVER = 0xFF4C5FDF.toInt()
        const val PRESSED = 0xFF4758DA.toInt()
        const val SUBTLE = 0xFFE6ECFF.toInt()
        const val SUBTLE_HOVER = 0xFFD7E0FF.toInt()
        const val TEXT = 0xFF3E4DB2.toInt()
        const val BORDER = 0xFF7189F3.toInt()
        const val FOCUS = 0xFF6B83FC.toInt()
        const val ON_ACCENT = 0xFFFFFFFF.toInt()
    }

    object AccentDark {
        const val PRIMARY = 0xFF8DA4FF.toInt()
        const val HOVER = 0xFF9CB1FF.toInt()
        const val PRESSED = 0xFFA7BAFF.toInt()
        const val SUBTLE = 0xFF181F44.toInt()
        const val SUBTLE_HOVER = 0xFF212B57.toInt()
        const val TEXT = 0xFF829AFF.toInt()
        const val BORDER = 0xFF5468CF.toInt()
        const val FOCUS = 0xFF7891FF.toInt()
        const val ON_ACCENT = 0xFF19191B.toInt()
    }

    // ── Semantic：四个独立色族，不从品牌色推导 ──────────────────
    // 顺序：solid / subtle / text / border / onSolid。
    //
    // onSolid **逐族算**，不是全套同一个墨色：鲜亮档下浅色 error.solid 只有白字达标
    //（#FFFFFF 4.64:1，墨字 3.78:1），其余七族都用 #19191B。
    // 想让红更强就用 error.text 或 error.border，别去压暗 solid。

    private const val INK = 0xFF19191B.toInt()
    private const val PAPER = 0xFFFFFFFF.toInt()

    object SemanticLight {
        val SUCCESS = intArrayOf(0xFF199F43.toInt(), 0xFFD5F8D9.toInt(), 0xFF006625.toInt(), 0xFF45A259.toInt(), INK)
        val WARNING = intArrayOf(0xFFF4AB00.toInt(), 0xFFFFEAC9.toInt(), 0xFF765000.toInt(), 0xFFBF8500.toInt(), INK)
        val ERROR = intArrayOf(0xFFD93632.toInt(), 0xFFFFE6E3.toInt(), 0xFFA02F2A.toInt(), 0xFFDE6F65.toInt(), PAPER)
        val INFO = intArrayOf(0xFF008BDA.toInt(), 0xFFDEEFFF.toInt(), 0xFF005B93.toInt(), 0xFF3496DE.toInt(), INK)
    }

    object SemanticDark {
        val SUCCESS = intArrayOf(0xFF59D974.toInt(), 0xFF082910.toInt(), 0xFF4EB463.toInt(), 0xFF0A772F.toInt(), INK)
        val WARNING = intArrayOf(0xFFFFBB40.toInt(), 0xFF301D00.toInt(), 0xFFD49400.toInt(), 0xFF8A5F00.toInt(), INK)
        val ERROR = intArrayOf(0xFFFF6B60.toInt(), 0xFF3A1411.toInt(), 0xFFF57D71.toInt(), 0xFFAE443D.toInt(), INK)
        val INFO = intArrayOf(0xFF5DB7FF.toInt(), 0xFF02243C.toInt(), 0xFF3CA7F5.toInt(), 0xFF006BAA.toInt(), INK)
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
     *
     * 全局 DESIGN.md 的 Cadence 标定表只给 Neutral / Accent / Semantic，
     * 课程色板是项目自己的：它跟 Accent 走同一个鲜亮方向会和「长春花蓝只做强调」
     * 冲突——课程块是全 App 面积最大的填充，这一片必须比 Accent 弱。
     * 要动它先跑 `CadenceMaterialContrastTest`，悬浮条的材质 Alpha 是按它标定的。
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
