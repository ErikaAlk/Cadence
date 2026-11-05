package click.erikaalk.cadence.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * 对外接口里计划的日期和时间写法：`yyyy-MM-dd`、`HH:mm`，都是本机时区的钟面时间。
 * 写错了报 [IllegalArgumentException]，它能穿过 Binder 原样回到调用方，别的异常不一定。
 */
object PlanText {
    // 默认的解析模式会把 24:00 读成 00:00
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)

    fun date(text: String): LocalDate = try {
        LocalDate.parse(text)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("日期要写成 yyyy-MM-dd：$text", e)
    }

    fun time(text: String): LocalTime = try {
        LocalTime.parse(text, TIME)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("时间要写成 HH:mm：$text", e)
    }

    fun time(time: LocalTime): String = time.format(TIME)
}
