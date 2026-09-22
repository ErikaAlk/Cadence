package click.erikaalk.cadence.designsystem

import androidx.compose.ui.graphics.toArgb
import click.erikaalk.cadence.model.ColorContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 悬浮导航条的材质厚度。
 *
 * 全局 2.1 要求「对比度基于**最终合成背景**测量，尤其注意 Blur、Mica 和半透明 Surface」。
 * 这条导航悬在课表网格上，背后是全 App 面积最大的彩色填充，所以合成背景不是 canvas，
 * 而是「材质层压在某一支课程色上」。
 *
 * 全局 4.6 给的默认材质 Alpha 是深色 0.44 / 浅色 0.48。Cadence 用 0.82 / 0.72，
 * 因为按默认值合成后，深色下选中标签压在黄色块上只有 1.74:1。
 * 冲突顺序是「可访问性底线 → 平台原生行为 → 项目覆盖 → 全局默认」，所以往厚了调。
 *
 * **这条测试是那个覆盖的依据。** 想让导航更通透就得先换课程色板，换完重跑它再定 Alpha，
 * 不许直接把数值改小。
 */
class CadenceMaterialContrastTest {

    private fun composite(materialArgb: Int, alpha: Float, backdropArgb: Int): Int =
        ColorContrast.blend(backdropArgb, materialArgb, alpha.toDouble())

    /** 导航条脚下可能出现的东西：11 支课程色，外加什么都没有时的 canvas。 */
    private fun backdrops(c: CadenceColors): List<Pair<String, Int>> =
        (0 until c.paletteSize).map { c.courseName(it) to c.courseColor(it).toArgb() } +
            ("canvas" to c.canvas.toArgb())

    private fun check(mode: String, c: CadenceColors, alpha: Float) {
        val material = c.surfaceElevated.toArgb()
        val labels = listOf(
            "未选中标签 text.secondary" to c.text.secondary.toArgb(),
            "选中标签 accent.text" to c.accent.text.toArgb(),
        )
        backdrops(c).forEach { (backdropName, backdrop) ->
            val bg = composite(material, alpha, backdrop)
            labels.forEach { (labelName, fg) ->
                val actual = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    actual >= 4.5,
                    "$mode 材质 α=$alpha 压在「$backdropName」上，$labelName 只有 %.2f:1".format(actual),
                )
            }
        }
    }

    @Test
    fun `有模糊时的材质厚度足以让两种标签都可读`() {
        check("Light", lightCadenceColors(), CadenceMaterial.LIGHT_MATERIAL_ALPHA)
        check("Dark", darkCadenceColors(), CadenceMaterial.DARK_MATERIAL_ALPHA)
    }

    @Test
    fun `没有模糊时的回退材质更厚`() {
        // API 31 以下没有 RenderEffect，那一层就是全部背景，只能更厚不能更薄
        assertTrue(
            CadenceMaterial.LIGHT_FALLBACK_ALPHA > CadenceMaterial.LIGHT_MATERIAL_ALPHA,
            "浅色回退材质必须比有模糊时更厚",
        )
        assertTrue(
            CadenceMaterial.DARK_FALLBACK_ALPHA > CadenceMaterial.DARK_MATERIAL_ALPHA,
            "深色回退材质必须比有模糊时更厚",
        )
        check("Light 回退", lightCadenceColors(), CadenceMaterial.LIGHT_FALLBACK_ALPHA)
        check("Dark 回退", darkCadenceColors(), CadenceMaterial.DARK_FALLBACK_ALPHA)
    }

    /**
     * 通栏顶栏。**合成背景集合和悬浮条不是同一组**，所以厚度也分别标定。
     *
     * 顶栏只在设置页那种滚动内容上开材质：底下经过的是 canvas、Card 和淡色底块。
     * 课表页那条顶栏根本不开材质（网格在星期表头下面滚，没东西从条后面过），
     * 所以课程色不在这一组里——把它们塞进来测，等于给一个不存在的场景加约束。
     *
     * **这一组的对比度不是决定厚度的那个约束。** 顶栏脚下全是同极性的中性面，
     * 材质再薄，深色底上的浅字和浅色底上的深字也都远超 4.5:1——实测把浅色那档
     * 调到 0.30 这条仍然是绿的。真正决定 0.72 / 0.66 的是"从底下经过的字认不认得出来"，
     * 那件事合成对比度表达不了，只能看。所以这里是**下限**不是依据；
     * 依据是 Android 基础参考的视觉标定，由 [顶栏厚度取自已确认的参考，不在本项目重新标定] 钉住。
     */
    private fun headerBackdrops(c: CadenceColors): List<Pair<String, Int>> = listOf(
        "canvas" to c.canvas.toArgb(),
        "surface" to c.surface.toArgb(),
        "surfaceSunken" to c.surfaceSunken.toArgb(),
        "accent.subtle" to c.accent.subtle.toArgb(),
    )

    private fun checkHeader(mode: String, c: CadenceColors, alpha: Float) {
        val material = c.surfaceElevated.toArgb()
        val labels = listOf(
            // 紧凑标题是 20sp，不到 WCAG 的大号文本下限，按 4.5 验
            "紧凑标题 text.primary" to c.text.primary.toArgb(),
            "操作图标 text.secondary" to c.text.secondary.toArgb(),
        )
        headerBackdrops(c).forEach { (backdropName, backdrop) ->
            val bg = composite(material, alpha, backdrop)
            labels.forEach { (labelName, fg) ->
                val actual = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    actual >= 4.5,
                    "$mode 顶栏材质 α=$alpha 压在「$backdropName」上，$labelName 只有 %.2f:1".format(actual),
                )
            }
        }
    }

    @Test
    fun `顶栏材质厚度足以承载紧凑标题和操作图标`() {
        checkHeader("Light", lightCadenceColors(), CadenceMaterial.HEADER_LIGHT_ALPHA)
        checkHeader("Dark", darkCadenceColors(), CadenceMaterial.HEADER_DARK_ALPHA)
    }

    @Test
    fun `顶栏厚度取自已确认的参考，不在本项目重新标定`() {
        // 0.72 / 0.66 来自 Android 基础参考（2026-09-07 用户看运行截图确认过），
        // 是**借来的视觉标定**：本项目没有重新在真机上核过"经过的字认不认得出"。
        // 上面那条对比度测试对这两个数不敏感，所以这里直接把值钉住——
        // 想改就得先在设备上做启用/关闭对照，改完连这条一起改。
        assertEquals(0.72f, CadenceMaterial.HEADER_LIGHT_ALPHA)
        assertEquals(0.66f, CadenceMaterial.HEADER_DARK_ALPHA)
        // 模糊半径同理：10dp 是全局默认，24dp 是参考按"糊到认不出"重标的结果
        assertEquals(24, CadenceMaterial.floatingBlurRadius.value.toInt())
    }

    @Test
    fun `顶栏比悬浮条薄是登记在案的，不是漏改`() {
        // Android 基础参考里顶栏（0.72 / 0.66）比悬浮条（0.48 / 0.44）厚，本项目深色下反过来。
        // 原因是脚下环境不同：本项目的悬浮条常年压在课程色块上，顶栏只在设置页出现。
        // 把这条钉住，免得下次有人"照参考"把两个值调成同一个方向。
        assertTrue(
            CadenceMaterial.HEADER_DARK_ALPHA < CadenceMaterial.DARK_MATERIAL_ALPHA,
            "深色下顶栏比悬浮条薄；要是这条不成立了，就该把上面那段覆盖说明一起改掉",
        )
        // 反过来：顶栏那一档拿去盖课程色是不够的，所以它不能顺手套给悬浮条
        val failed = runCatching {
            check("Dark", darkCadenceColors(), CadenceMaterial.HEADER_DARK_ALPHA)
        }.isFailure
        assertTrue(failed, "顶栏那一档要是也盖得住课程色，两条条就该合并成一个值")
    }

    /**
     * 短决定弹窗面板。
     *
     * 合成顺序是**页面 → 面板材质**两层，**中间没有 `scrim`**。
     * 遮罩层和面板是兄弟节点，面板的 haze 采的是页面那份源，遮罩自己不在里面。
     *
     * 第一版就是照"页面 → scrim → 面板"三层写的，结论偏乐观：深色 0.68 那一档
     * 照三层算 5.67:1，照实际的两层算只有 3.16:1。**别改回三层。**
     *
     * 弹窗可以开在任何页面上——「本周是第几周」就是从课表页的提示条点进来的，
     * 后方是整屏课程色。所以这一组把 11 支课程色也算进去。
     */
    private fun panelBackdrops(c: CadenceColors): List<Pair<String, Int>> =
        (0 until c.paletteSize).map { c.courseName(it) to c.courseColor(it).toArgb() } +
            listOf(
                "canvas" to c.canvas.toArgb(),
                "surface" to c.surface.toArgb(),
                "surfaceElevated" to c.surfaceElevated.toArgb(),
            )

    private fun checkPanel(mode: String, c: CadenceColors) =
        checkPanelAt(mode, c, CadenceMaterial.panelAlpha(c.isDark))

    private fun checkPanelAt(mode: String, c: CadenceColors, alpha: Float) {
        val labels = listOf(
            "面板标题 text.primary" to c.text.primary.toArgb(),
            "面板正文 text.secondary" to c.text.secondary.toArgb(),
            "选中项 accent.text" to c.accent.text.toArgb(),
        )
        panelBackdrops(c).forEach { (name, page) ->
            val bg = composite(c.surfaceElevated.toArgb(), alpha, page)
            labels.forEach { (labelName, fg) ->
                val actual = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    actual >= 4.5,
                    "$mode 弹窗开在「$name」上，$labelName 只有 %.2f:1".format(actual),
                )
            }
        }
    }

    @Test
    fun `弹窗面板的两层合成之后文字仍然可读`() {
        checkPanel("Light", lightCadenceColors())
        checkPanel("Dark", darkCadenceColors())
    }

    @Test
    fun `参考给的面板厚度在本项目不成立，所以才有这条覆盖`() {
        // 参考那套样板的弹窗后方只有 canvas 和 Card，本项目的能开在整屏课程色上。
        // 把"0.62 / 0.68 确实过不了"钉住，免得下次有人照着参考把它调回去。
        listOf(
            "Light" to (lightCadenceColors() to 0.62f),
            "Dark" to (darkCadenceColors() to 0.68f),
        ).forEach { (mode, pair) ->
            val failed = runCatching { checkPanelAt(mode, pair.first, pair.second) }.isFailure
            assertTrue(failed, "$mode 参考的 ${pair.second} 要是够了，就该把项目覆盖删掉而不是留着")
        }
    }

    @Test
    fun `弹窗的两层是两个角色，不是一层变厚`() {
        // 面板比悬浮条厚（它要承载标题、正文和选项行，后方可能是任何内容），
        // 但整页虚化那一层比顶栏糊得**轻**——它要把页面推远且仍认得出，
        // 糊过头就成了一块灰板。两条方向相反，正是"两个角色"的意思。
        assertTrue(
            CadenceMaterial.dialogPanelBlurRadius > CadenceMaterial.dialogBackdropBlurRadius,
            "面板必须比整页虚化更糊，否则分不出前后",
        )
        assertTrue(
            CadenceMaterial.dialogBackdropBlurRadius < CadenceMaterial.floatingBlurRadius,
            "整页虚化要比顶栏轻：顶栏要的是认不出，这一层要的是推远但认得出",
        )
    }

    @Test
    fun `全局默认的材质厚度在本项目不成立，所以才有这条覆盖`() {
        // 覆盖不是随手改的：全局默认值确实过不了，把它钉下来，
        // 免得下次有人"照规范"把 Alpha 改回 0.44 / 0.48。
        val failed = runCatching { check("Dark", darkCadenceColors(), 0.44f) }.isFailure
        assertTrue(failed, "全局默认 0.44 要是够了，就该把项目覆盖删掉而不是留着")
    }
}
