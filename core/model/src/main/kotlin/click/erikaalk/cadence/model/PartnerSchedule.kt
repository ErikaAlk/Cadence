package click.erikaalk.cadence.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * TA 的课表。从轻屿课表（mikcb）的共享文件解析出来的，**整份只读、整份替换**。
 *
 * 它不进数据库：没有本地编辑，没有增量合并，下一次拉取直接覆盖。
 * 建 Room 表反而要为它写迁移和 DiffEngine，而这两样它都不需要。
 *
 * 节次故意不带过来。对方多半是另一所学校，作息和我们不是一套，
 * 「第 3 节」在两边指的不是同一段时间——对齐只能按 [PartnerSession.startTime]。
 */
data class PartnerSchedule(
    val name: String,
    /**
     * 对方第 1 教学周的周一。
     *
     * 周次对齐全靠它：两个人开学日期不同是常态，用它换算成日期再对回我的周次，
     * 比让用户手填一个"差几周"的偏移准得多，也不用在换学期时重新填一次。
     * 对方没填开学日期时为 null，这时无法对齐，整份课表就不显示。
     */
    val firstMonday: LocalDate?,
    val totalWeeks: Int,
    val sessions: List<PartnerSession>,
) {
    private val byDay by lazy { sessions.groupBy { it.dayOfWeek } }

    fun sessionsOn(day: DayOfWeek): List<PartnerSession> = byDay[day].orEmpty()
}

/** TA 的一次课。时间是绝对的，节次不是，所以只留时间。 */
data class PartnerSession(
    val id: String,
    val name: String,
    val teacher: String? = null,
    val location: String? = null,
    val dayOfWeek: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val weeks: WeekSet,
)
