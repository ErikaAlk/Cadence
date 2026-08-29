package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.PeriodDefinition
import click.erikaalk.cadence.model.PeriodSchedule
import java.time.LocalTime

/**
 * 兰州大学作息。**这是兰大专属数据，只能待在这个模块里**——
 * Cadence 核心只认识 periodNumber，别把这些时间搬到 UI 或 Widget 去。
 *
 * 事实来源：兰大官方「本科生课程表」页面（2026-08-29 用户截图核对，逐节对过）。
 * 规律是每小节 45 分钟、课间 10 分钟，上午与下午各自第 2 节后有 20 分钟大课间；
 * 晚上从 19:00 起，只有 9、10 两节。
 *
 * 官方作息里 20:40 之后理论上还有一大节，但实际从没排过课，所以不列。
 * 真要用到时在这里加一行即可，课表核心只认 periodNumber，不受影响。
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
        ),
    )

    /** 每节 45 分钟。 */
    private const val CLASS_MINUTES = 45L

    private fun period(number: Int, hour: Int, minute: Int): PeriodDefinition {
        val start = LocalTime.of(hour, minute)
        return PeriodDefinition(number, start, start.plusMinutes(CLASS_MINUTES))
    }
}
