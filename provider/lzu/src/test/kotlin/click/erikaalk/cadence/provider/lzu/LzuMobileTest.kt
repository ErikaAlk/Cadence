package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.WeekSet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.*

class LzuMobileTest {
    @Test fun `登录结果拒绝非文本令牌和无效请求头`() {
        for (data in listOf(
            """{"login_token":false,"gateway_token":"ok"}""",
            """{"login_token":"ok","gateway_token":"abc\n"}""",
            """{"login_token":"ok","gateway_token":"null"}""",
        )) {
            val result = LzuMobile.loginResponse(Json.parseToJsonElement("""{"code":1,"data":$data}""").jsonObject)
            assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(result)
        }
    }

    @Test fun `同一课程分教室连排时每间教室各自合并`() {
        val rows = listOf("10000000000000", "01000000000000").flatMap { mask ->
            listOf("A101", "B202").map { room ->
                Json.parseToJsonElement("""{"kcmc":"物理实验","jc":"$mask","skjsl":"$room","skxql":"1","week":"2"}""").jsonObject
            }
        }
        val result = assertIs<click.erikaalk.cadence.provider.ProviderResult.Success<click.erikaalk.cadence.model.NormalizedSchedule>>(LzuMobile.normalize(rows))
        val sessions = result.value.courses.single().sessions
        assertEquals(2, sessions.size)
        assertEquals(setOf("A101", "B202"), sessions.map { it.location }.toSet())
        assertTrue(sessions.all { it.startPeriod == 1 && it.endPeriod == 2 })
    }

    @Test fun `学校节次为空时返回解析失败并保留同步调用`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"张冠茂","jc":null,"skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val result = assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.normalize(listOf(row)))
        assertIs<click.erikaalk.cadence.provider.ProviderError.ParseFailed>(result.error)
    }

    @Test fun `学校周次格式不完整时返回解析失败`() {
        val row = Json.parseToJsonElement("""{"kcmc":"通信原理","jc":"11000000000000","skxql":"2","week":"1,2,"}""").jsonObject
        val result = assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.normalize(listOf(row)))
        assertIs<click.erikaalk.cadence.provider.ProviderError.ParseFailed>(result.error)
    }
    @Test fun `移动端加密保留中文及完整分组边界`() {
        for (text in listOf("学校账号", "1234567890123456", "{\"app_os\":2,\"name\":\"\",\"pwd\":\"\"}")) {
            val encrypted = MobileCipher.encrypt(text)
            assertEquals(0, encrypted.length % 32)
            assertEquals(text, MobileCipher.decrypt(encrypted))
        }
    }

    @Test fun `上游真实课表示例保留课程匹配标识及完整周次`() {
        val row = Json.parseToJsonElement("""{"kch":"105404003","kcmc":"通信原理","jsxm":"张冠茂","jc":"11000000000000","skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16"}""").jsonObject
        val course = assertIs<click.erikaalk.cadence.provider.ProviderResult.Success<click.erikaalk.cadence.model.NormalizedSchedule>>(LzuMobile.normalize(listOf(row))).value.courses.single()
        assertNull(course.sourceCourseId)
        assertEquals("lzu#name:通信原理", course.stableKey("lzu"))
        val session = course.sessions.single()
        assertEquals(1, session.startPeriod)
        assertEquals(2, session.endPeriod)
        assertEquals(2, session.dayOfWeek.value)
        assertEquals(WeekSet.range(1, 16), session.weeks)
        assertEquals("秦岭堂B404", session.location)
    }

    @Test fun `连续节次记录沿用网页合并规则`() {
        val first = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"张冠茂","jc":"10000000000000","skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val second = Json.parseToJsonElement("""{"kcmc":"通信原理","jsxm":"张冠茂","jc":"01000000000000","skjsl":"秦岭堂B404","skxql":"2","week":"1,2,3"}""").jsonObject
        val sessions = assertIs<click.erikaalk.cadence.provider.ProviderResult.Success<click.erikaalk.cadence.model.NormalizedSchedule>>(LzuMobile.normalize(listOf(first, second))).value.courses.single().sessions
        assertEquals(1, sessions.size)
        val session = sessions.single()
        assertEquals(1, session.startPeriod)
        assertEquals(2, session.endPeriod)
    }

    @Test fun `校历缺少总周数时返回明确失败`() {
        val root = Json.parseToJsonElement("""{"code":1,"data":{}}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.calendarResponse(root))
    }

    @Test fun `校历使用学校实际返回的zzs字段`() {
        val root = Json.parseToJsonElement("""{"code":1,"data":{"zzs":"20"}}""").jsonObject
        val result = assertIs<click.erikaalk.cadence.provider.ProviderResult.Success<Int>>(LzuMobile.calendarResponse(root))
        assertEquals(20, result.value)
    }

    @Test fun `登录与课表的空数据不会造成未处理异常`() {
        val empty = Json.parseToJsonElement("""{"code":1,"data":null}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.loginResponse(empty))
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.calendarResponse(empty))
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.scheduleResponse(empty))
        val invalid = Json.parseToJsonElement("""{"code":1,"data":[null]}""").jsonObject
        assertIs<click.erikaalk.cadence.provider.ProviderResult.Failure>(LzuMobile.scheduleResponse(invalid))
    }
}
