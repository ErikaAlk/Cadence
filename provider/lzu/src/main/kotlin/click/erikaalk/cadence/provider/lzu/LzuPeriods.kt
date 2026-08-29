package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import java.time.LocalTime

/**
 * 兰州大学作息。**这是兰大专属数据，只能待在这个模块里**——
 * Cadence 核心只认识 periodNumber，别把这些时间搬到 UI 或 Widget 去。
 *
 * 事实来源：每小节 45 分钟、相邻小节间休息 10 分钟（设计需求 §6），
 * 上午第一节 08:30、下午第一节 14:30（用户确认）。
 * 上午与下午各自的第 2 节结束后有 20 分钟的大课间。
 *
 * ⚠ 晚上 9-11 节的时间尚未与学校核实，属于合理推断；
 *   要改只改这一处，课表核心不受影响。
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
            period(9, 19, 30),
            period(10, 20, 25),
            period(11, 21, 20),
        ),
    )

    /** 每节 45 分钟。 */
    private const val CLASS_MINUTES = 45L

    private fun period(number: Int, hour: Int, minute: Int): PeriodDefinition {
        val start = LocalTime.of(hour, minute)
        return PeriodDefinition(number, start, start.plusMinutes(CLASS_MINUTES))
    }
}
