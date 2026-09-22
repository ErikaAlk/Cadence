package click.erikaalk.cadence.designsystem

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 字号 Token 的解析结果。
 *
 * 全局 10.1 门槛第 6 条要求开发构建能输出解析后的 Typography，且
 * 「同平台项目在 fontScale=1.0 下的字号与行高必须逐项一致」。这条测试就是那个闸门：
 * 表里是**全局规范 Mobile 那一列的原值**，改主题时对不上就红。
 */
class CadenceTypeTest {

    private val expected = mapOf(
        "pageTitle" to (24 to 30),
        "title" to (20 to 26),
        "sectionTitle" to (17 to 22),
        "body" to (15 to 21),
        "secondary" to (13 to 18),
        "caption" to (12 to 16),
        "metric" to (24 to 30),
        "button" to (15 to 20),
        "mono" to (14 to 20),
    )

    private val actual = mapOf(
        "pageTitle" to CadenceType.pageTitle,
        "title" to CadenceType.title,
        "sectionTitle" to CadenceType.sectionTitle,
        "body" to CadenceType.body,
        "secondary" to CadenceType.secondary,
        "caption" to CadenceType.caption,
        "metric" to CadenceType.metric,
        "button" to CadenceType.button,
        "mono" to CadenceType.mono,
    )

    @Test
    fun `九个角色的字号行高与全局 Mobile 表逐项一致`() {
        expected.forEach { (name, want) ->
            val style = actual.getValue(name)
            assertEquals(
                want,
                style.fontSize.value.toInt() to style.lineHeight.value.toInt(),
                "$name 的字号/行高对不上全局 Mobile 表",
            )
        }
    }

    @Test
    fun `组标题必须大于行标题`() {
        // 组标题比它统辖的行标题小的话层级是反的，旧版就犯过（11sp 灰字当组标题）
        assertTrue(
            CadenceType.sectionTitle.fontSize.value > CadenceType.body.fontSize.value,
            "sectionTitle 必须大于 body",
        )
    }

    @Test
    fun `课表密集档只在网格里用，且都小于 caption`() {
        // 这三档是登记在案的项目覆盖，不许反过来比正文还大
        listOf(CadenceType.gridTitle, CadenceType.gridDetail, CadenceType.gridTime).forEach {
            assertTrue(
                it.fontSize.value <= CadenceType.caption.fontSize.value,
                "网格密集档不能大于 caption",
            )
        }
    }

    @Test
    fun `解析表能输出且覆盖全部角色`() {
        val table = CadenceType.resolvedTable()
        (expected.keys + listOf("gridTitle", "gridDetail", "gridTime")).forEach {
            assertTrue(table.contains(it), "解析表里缺 $it")
        }
    }

    @Test
    fun `解析表带着规范版本号`() {
        // 全局 10.1：跨项目视觉对比只在 designSystemRevision 一致时验收，
        // 所以这个版本号必须跟着解析结果一起打出来，不能只写在文档里。
        assertEquals("2026.09.05-material-contract", CADENCE_DESIGN_SYSTEM_REVISION)
        assertTrue(
            CadenceType.resolvedTable().contains(CADENCE_DESIGN_SYSTEM_REVISION),
            "解析表里要带上 designSystemRevision",
        )
    }
}
