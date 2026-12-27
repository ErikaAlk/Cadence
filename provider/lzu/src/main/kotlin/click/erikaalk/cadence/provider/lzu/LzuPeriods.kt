package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import java.time.Duration
import java.time.LocalTime

/**
 * 兰州大学作息。**这是兰大专属数据，只能待在这个模块里**——
 * Cadence 核心只认识 periodNumber，别把这些时间搬到 UI 或 Widget 去。
 *
 * 事实来源：兰大官方「本科生课程表」页面（2026-08-29 用户截图核对，逐节对过）。
 * 规律是每小节 45 分钟、课间 10 分钟，上午与下午各自第 2 节后有 20 分钟大课间；
 * 晚上从 19:00 起，只有 9、10 两节。
 *
 * 第 11、12 节（20:50 / 21:45）真的会排课——2026 秋「职业生涯发展与规划」就是
 * 周一 9-11 节，所以别再把它们当成"理论上存在但没人用"删掉。
 *
 * 「中午1节」12:20 和「中午2节」13:25 页面上是有的，但不在 1-12 的编号体系里，
 * 中午行不参与节次编号。检测到中午课程时停止导入，保留原课表。
 */
object LzuPeriods {

    const val ID = "lzu-default"

    val schedule: PeriodSchedule = PeriodSchedule(
        id = ID,
        name = "兰州大学作息",
        periods = listOf(
            period(1, 8, 30),
            period(2, 9, 25),
            period(3, 10, 30),
            period(4, 11, 25),
            period(5, 14, 30),
            period(6, 15, 25),
            period(7, 16, 30),
            period(8, 17, 25),
            period(9, 19, 0),
            period(10, 19, 55),
            period(11, 20, 50),
            period(12, 21, 45),
        ),
    )

    /** 校内大课间最长 20 分钟，更长的间隔隔开上午、下午和晚间。 */
    internal val longBreaksAfter = schedule.periods.zipWithNext().mapNotNull { (current, next) ->
        current.periodNumber.takeIf { Duration.between(current.endTime, next.startTime).toMinutes() > 20 }
    }.toSet()

    /** 每节 45 分钟。 */
    private const val CLASS_MINUTES = 45L

    private fun period(number: Int, hour: Int, minute: Int): PeriodDefinition {
        val start = LocalTime.of(hour, minute)
        return PeriodDefinition(number, start, start.plusMinutes(CLASS_MINUTES))
    }
}
