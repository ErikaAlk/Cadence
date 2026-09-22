package click.erikaalk.cadence.designsystem

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * 悬浮材质的两档厚度。
 *
 * [Floating] 是窄胶囊导航条：它悬在课表网格上，脚下是全 App 面积最大的彩色填充。
 * [Header] 是通栏顶栏：它只出现在设置页那种滚动内容上，脚下是 canvas 和 Card。
 *
 * 两条条的脚下环境不同，所以**分别标定**，不许互相顶替，也不许"顺手统一"。
 * 参考实现里顶栏比悬浮条厚（0.72 / 0.66 对 0.48 / 0.44），本项目深色下反过来
 * ——那是因为本项目的悬浮条要盖住课程色，不是因为哪一条更重要。
 * 依据在 [CadenceMaterialContrastTest]，改之前先跑它。
 */
enum class CadenceMaterialWeight { Floating, Header }

/**
 * 材质层级。
 *
 * 两组材质角色，**分工不同，不许互相顶替**：
 *
 * 1. `material.floating`——顶栏和悬浮导航条。长期存在、轻薄，内容从它后面滚过去。
 *    三层叠成：实时采样后方内容再高斯模糊 → 半透明材质层 → 镜面描边（通栏顶栏不描）。
 * 2. 短决定弹窗的两层——**后方整页虚化**和**面板自身材质**是两个独立角色。
 *    整页虚化负责把后方内容推远并压暗（模糊 + `scrim`），面板材质负责让弹窗看起来
 *    浮在上面（更大的模糊半径 + 更厚的材质层）。
 *    参考页面明确写过这一条：**只实现其中一层不能声称两层都做了。**
 *
 * 页面底层用 `canvas` 实色（没有 Mica 这种系统底材）。
 *
 * **长内容 Sheet 不进这套材质。** 全局 4.5 的场景契约把"长表单、详情 Sheet"和
 * "短菜单、短决定弹窗"分开：密集文字和输入用实色 Surface，不强制整张玻璃。
 * 参考页面也写着「长内容 Sheet 仍须单独校准，不能把短外观弹窗自动推广到所有浮层」。
 * 所以课程详情、手动添加课程、情侣课表、解析诊断都留在实色 `surfaceElevated` 上。
 *
 * **一个视觉区域只有一个主要材质层级**：不要 Canvas、Card、Button、Tab 全部玻璃化。
 * 材质也不能成为文字可读的前提——不支持时按语义实色回退，功能一样成立。
 *
 * `material.floating` 由三层叠成（全局 4.6），从下到上：
 * 实时采样导航条背后的内容再高斯模糊 → 半透明材质层 → 镜面描边。
 * 三层都在 [Modifier.floatingMaterial] 里，调用方不用自己拼。
 */
object CadenceMaterial {

    /**
     * 有没有真模糊。
     *
     * 交给 haze 判断，不自己查 `Build.VERSION.SDK_INT`——它除了 API 31 起的
     * `RenderEffect`，在更老的系统上还有 RenderScript 那条路，能力边界由它自己说了算。
     */
    val isBlurSupported: Boolean get() = HazeDefaults.blurEnabled()

    /**
     * 悬浮条 / 顶栏的模糊半径。
     *
     * **从 10dp 提到 24dp**（Android 基础参考 2026-09-07）。10dp 是全局 4.6 的默认值，
     * 它配在窄胶囊上还行，配通栏顶栏就核太小：状态栏一带和紧凑标题两侧能看清
     * 从底下经过的字形残影。这一层的职责是让经过它后面的文字**认不出来**，
     * 所以按这个目的重标；材质厚度不动，有 [CadenceMaterialContrastTest] 钉着。
     */
    val floatingBlurRadius = 24.dp

    /**
     * 弹窗后方整页虚化的半径。
     *
     * 参考样板在 Web 上是 `blur(10px)` 遮罩 + `blur(40px)` 面板。CSS px 不能直接当 dp 用
     * （不同引擎的高斯核和采样都不一样），所以只沿用**关系**：整页比悬浮条糊一档，
     * 面板再比整页糊一倍，让两层一眼能分出前后。取值跟 Android 基础参考。
     *
     * 它比 [floatingBlurRadius] 小不是矛盾：两层的目的不同。整页这一层要把页面
     * **推远但仍认得出**，糊过头就成了一块灰板；顶栏那一层要的正好是认不出来。
     */
    val dialogBackdropBlurRadius = 16.dp

    /** 弹窗面板自己的模糊半径。比整页更狠，面板才像"浮在上面"而不是"挖了个洞"。 */
    val dialogPanelBlurRadius = 32.dp

    /**
     * 弹窗面板材质层的厚度。**两档都是登记在案的覆盖**（参考给的是 0.62 / 0.68）。
     *
     * ## 合成背景里**没有** `scrim`
     *
     * 这一条最容易搞错，第一版就错了：遮罩层和面板是**兄弟节点**，
     * 而面板的 haze 采的是 [dialogBackdropMaterial] 所采的同一份源（页面 + 两条悬浮层），
     * 遮罩自己不在那份源里。所以面板底下是**没压暗的页面**，不是压暗之后的。
     *
     * 按"页面 → scrim → 面板"三层算会得出偏乐观的结论：深色下 0.68 那一档
     * 照三层算是 5.67:1，照实际的两层算只有 **3.16:1**。
     * [CadenceMaterialContrastTest] 现在按实际顺序验，别改回三层。
     *
     * ## 为什么比参考厚
     *
     * 参考里那套样板的弹窗后方只有 canvas 和 Card；本项目的能开在整屏课程色上
     * ——「本周是第几周」就是从课表页的提示条点进来的。卡下限的一直是
     * 选中项那个勾（`accent.text`）压在最亮的一支课程色上。
     *
     * - 浅色 0.72（最低 5.09:1）。和悬浮条那一档同值：同一个原因，同一个厚度。
     * - 深色 0.86（最低 4.98:1）。门槛是 0.82（4.52:1），**没有取它**——压着线过，
     *   换一次课程色板就会掉下去。
     *
     * 想让弹窗更通透只有一条路：先换课程色板，换完重跑那条测试再定。
     */
    const val PANEL_LIGHT_ALPHA = 0.72f
    const val PANEL_DARK_ALPHA = 0.86f

    fun panelAlpha(isDark: Boolean): Float = if (isDark) PANEL_DARK_ALPHA else PANEL_LIGHT_ALPHA

    /**
     * 镜面描边：上亮下暗的竖直渐变，压在材质层最上面。
     *
     * 它是 `material.floating` 的一部分（全局 4.6），不是普通 Border，
     * 所以和 `elevation.2` 的阴影同时存在不算"Border 与 Shadow 一起用"。
     */
    val specularStrokeWidth = 0.75.dp

    fun specularBrush(colors: CadenceColors): Brush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (colors.isDark) 0.30f else 0.90f),
            Color.White.copy(alpha = 0f),
        ),
    )

    /**
     * 压在模糊之上的那层底色。
     *
     * **这是登记在案的项目覆盖**：全局 4.6 的默认材质 Alpha 是深色 0.44 / 浅色 0.48，
     * Cadence 用 0.82 / 0.72。原因是这条导航悬在课表网格上，背后是全 App 面积最大的
     * 彩色填充。按全局 2.1「基于最终合成背景测量」拿 11 支课程色逐一合成后：
     *
     * - 深色 0.44 时，选中标签（`accent.text`）压在黄色块上只有 1.74:1，
     *   要 0.82 才回到 4.5:1（合成后 4.52:1）——鲜亮档的 `surfaceElevated` 比上一版更深，
     *   同一个 0.78 已经不够了；
     * - 浅色 0.48 时是 3.62:1，要 0.64 才够（同样是 `accent.text` 卡下限），
     *   现有的 0.72 已经满足，不动。
     *
     * 全局 10.1 的冲突顺序是「可访问性底线 → 平台原生行为 → 项目覆盖 → 全局默认」，
     * 所以这里往厚了调，而不是把标签颜色改亮。想更通透就得先换掉课程色板，
     * 换完必须重跑 [CadenceMaterialContrastTest] 再定 Alpha。
     */
    fun floatingScrimAlpha(
        isDark: Boolean,
        blurred: Boolean,
        weight: CadenceMaterialWeight = CadenceMaterialWeight.Floating,
    ): Float = when {
        // 没有模糊时这一层就是全部背景，两种条共用同一档回退厚度
        !blurred -> if (isDark) DARK_FALLBACK_ALPHA else LIGHT_FALLBACK_ALPHA
        weight == CadenceMaterialWeight.Header -> if (isDark) HEADER_DARK_ALPHA else HEADER_LIGHT_ALPHA
        isDark -> DARK_MATERIAL_ALPHA
        else -> LIGHT_MATERIAL_ALPHA
    }

    const val DARK_MATERIAL_ALPHA = 0.82f
    const val LIGHT_MATERIAL_ALPHA = 0.72f

    /**
     * **通栏顶栏的材质厚度。**取 Android 基础参考的确认值（浅 0.72 / 深 0.66）。
     *
     * 它比悬浮条**薄**（深色下 0.66 对 0.82），和参考里的关系正好相反。原因是脚下环境不同：
     * 悬浮条常年压在课程色块上，顶栏只在设置页那种滚动内容上出现，底下是 canvas 和 Card。
     * 按全局 2.1「基于最终合成背景测量」逐面合成后这一档够用，见 [CadenceMaterialContrastTest]。
     *
     * 课表页那条顶栏**根本不开材质**：网格在星期表头下面滚，没有任何东西从条后面过，
     * 开一层材质只是白糊一道。所以顶栏的合成背景集合里不含课程色。
     */
    const val HEADER_LIGHT_ALPHA = 0.72f
    const val HEADER_DARK_ALPHA = 0.66f

    /** 没有模糊能力时这一层就是全部背景，所以要比有模糊时更厚。 */
    const val DARK_FALLBACK_ALPHA = 0.94f
    const val LIGHT_FALLBACK_ALPHA = 0.96f

    internal fun floatingStyle(colors: CadenceColors, weight: CadenceMaterialWeight) = HazeStyle(
        // 内容真透出来时兜底的底色，也是 haze 算回退色用的参考
        backgroundColor = colors.canvas,
        tint = HazeTint(
            colors.surfaceElevated.copy(alpha = floatingScrimAlpha(colors.isDark, true, weight)),
        ),
        blurRadius = floatingBlurRadius,
        // 不要胶片颗粒。规范里的三层没有它，加了只是装饰
        noiseFactor = 0f,
        fallbackTint = HazeTint(
            colors.surfaceElevated.copy(alpha = floatingScrimAlpha(colors.isDark, false)),
        ),
    )

    internal fun backdropStyle(colors: CadenceColors) = HazeStyle(
        backgroundColor = colors.canvas,
        // tint 就是 scrim：整页虚化和压暗是同一层画出来的，但它们是两件事——
        // 没有模糊能力时 scrim 仍在（见 fallbackTint），关掉 scrim 界面就没有模态感了
        tint = HazeTint(colors.scrim),
        blurRadius = dialogBackdropBlurRadius,
        noiseFactor = 0f,
        fallbackTint = HazeTint(colors.scrim),
    )

    internal fun panelStyle(colors: CadenceColors) = HazeStyle(
        backgroundColor = colors.canvas,
        tint = HazeTint(colors.surfaceElevated.copy(alpha = panelAlpha(colors.isDark))),
        blurRadius = dialogPanelBlurRadius,
        noiseFactor = 0f,
        // 没有模糊时面板退回实色：那一层就是全部背景，半透明而不模糊不是可读性回退
        fallbackTint = HazeTint(colors.surfaceElevated),
    )
}

/**
 * 悬浮材质要采样的那块内容。
 *
 * 采样、模糊和回退都交给 [haze](https://github.com/chrisbanes/haze)：全局 4.6 明确
 * **不许手写 GraphicsLayer 采样**，因为那条路要同时解决五件事（录制 API 用对、
 * 一次 draw 只能 `drawContent()` 一次、带 `renderEffect` 的节点里画不出嵌套图层、
 * 子容器滚动不会让祖先重绘、采样区太小会边缘发锐中间发脏），
 * 而这五条**都不报错、只是效果不对**，靠看是看不出原因的。
 *
 * 这个类把 haze 的类型挡在 designsystem 里，页面只认 [CadenceBackdrop]。
 */
@Stable
class CadenceBackdrop internal constructor(internal val haze: HazeState)

@Composable
fun rememberBackdrop(): CadenceBackdrop {
    val haze = rememberHazeState()
    return remember(haze) { CadenceBackdrop(haze) }
}

/**
 * 挂在**页面内容**上：告诉材质该采样哪一块。
 *
 * 悬浮条自己必须在这个范围**之外**，不然会采样到它自己。
 */
fun Modifier.provideBackdrop(backdrop: CadenceBackdrop): Modifier = hazeSource(backdrop.haze)

/**
 * 挂在**悬浮条**上：一次给全 `material.floating` 的三层——
 * 背后内容的高斯模糊、半透明材质层、镜面描边。
 *
 * [shape] 只用来画镜面描边；材质本身的形状由调用方在这之前 `clip` 出来。
 *
 * [specularStroke] = false 给**通栏顶栏**用：它的左右边就是屏幕边，
 * 描一圈等于沿着屏幕边缘画一道亮线。镜面描边只在真正悬浮、四边都看得见的条上成立。
 */
@Composable
fun Modifier.floatingMaterial(
    backdrop: CadenceBackdrop,
    shape: Shape,
    specularStroke: Boolean = true,
    weight: CadenceMaterialWeight = CadenceMaterialWeight.Floating,
): Modifier {
    val colors = cadenceColors
    return this
        .hazeEffect(state = backdrop.haze, style = CadenceMaterial.floatingStyle(colors, weight))
        .then(
            if (specularStroke) {
                Modifier.border(
                    width = CadenceMaterial.specularStrokeWidth,
                    brush = CadenceMaterial.specularBrush(colors),
                    shape = shape,
                )
            } else {
                Modifier
            },
        )
}

/**
 * 弹窗后方的**整页虚化 + 遮罩**。铺满整屏，画在 `layer.dialog` 那一层上。
 *
 * 采样源要用**整屏那一份**（连悬浮导航条一起包进去），这样虚化里还看得见被推远的导航条，
 * 而不是让它凭空消失。全局 2.5 同时要求 Scrim 盖住导航，所以调用方要把弹窗放在
 * 根 Box 的最后——导航不能浮在 Scrim 之上。
 *
 * 没有模糊能力时只剩遮罩：半透明但未模糊的层不是通用可读性回退，
 * 但"压暗"本身是模态语义的一部分，任何模式下都得在。
 */
@Composable
fun Modifier.dialogBackdropMaterial(backdrop: CadenceBackdrop): Modifier =
    hazeEffect(state = backdrop.haze, style = CadenceMaterial.backdropStyle(cadenceColors))

/**
 * 弹窗**面板自己的材质**。和上面那层是两个角色，缺一层就不算做完。
 *
 * [shape] 只用来画镜面描边；面板形状由调用方 `clip`。
 */
@Composable
fun Modifier.dialogPanelMaterial(backdrop: CadenceBackdrop, shape: Shape): Modifier {
    val colors = cadenceColors
    return this
        .hazeEffect(state = backdrop.haze, style = CadenceMaterial.panelStyle(colors))
        .border(
            width = CadenceMaterial.specularStrokeWidth,
            brush = CadenceMaterial.specularBrush(colors),
            shape = shape,
        )
}
