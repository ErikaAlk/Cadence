package click.erikaalk.cadence.model

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Provider 吐出来的、已经归一化的课表。
 *
 * 学校返回的任何 HTML / JSON / 奇怪字段都必须在 Provider 内部消化掉，
 * 到这一层就只剩 Cadence 自己的概念。UI / Widget / 提醒永远不会看到学校的原始结构。
 */
data class NormalizedSchedule(
    val sourceId: String,
    val semester: RemoteSemester?,
    val courses: List<NormalizedCourse>,
    /** 学校自己的作息；给不出就用 Cadence 的默认作息。 */
    val periodSchedule: PeriodSchedule? = null,
)

data class RemoteSemester(
    val remoteTermId: String?,
    val name: String,
    val startDate: LocalDate,
    val totalWeeks: Int,
)

data class NormalizedCourse(
    val sourceCourseId: String?,
    val officialName: String,
    val sessions: List<NormalizedSession>,
) {
    /** 与 [Course.stableKey] 保持同一套规则，否则同步会认不出同一门课。 */
    fun stableKey(sourceId: String): String =
        if (!sourceCourseId.isNullOrBlank()) "$sourceId#$sourceCourseId"
        else "$sourceId#name:$officialName"
}

data class NormalizedSession(
    val sourceSessionId: String?,
    val dayOfWeek: DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
    val weeks: WeekSet,
    val teacher: String? = null,
    val location: String? = null,
    val note: String? = null,
    /** 合并重叠排课前的独立时段，供同步保留用户单独修改过的节次。 */
    val originalPeriods: List<IntRange> = emptyList(),
    /** 同一组跨周重叠课时共用合并前的记录，以便保留旧课表中的分段修改。 */
    val beforeWeekMerge: List<NormalizedSession> = emptyList(),
) {
    val hasMergedPeriods: Boolean get() = originalPeriods.isNotEmpty() || beforeWeekMerge.isNotEmpty()
}
