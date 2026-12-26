package click.erikaalk.cadence.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * 计划里的一项：某一天要做的一件事。[start]、[end] 都有就是定了时间的学习或任务，都没有就是当天的待办。
 *
 * 计划按真实日期存，和周次、单双周、放假调休都没有关系：开学日期改了、那天放假了，它还在那一天。
 * 它也不算课：不进对外接口的 classes、提醒、小组件、情侣课表和 ICS。
 */
data class PlanItem(
    val id: String,
    /** [SOURCE_USER] 是本人在 Cadence 里加的，否则是写入它的应用包名。 */
    val source: String,
    /** 写入它的应用叫什么，写入时记下来给界面显示。本人加的是 null。 */
    val sourceName: String? = null,
    val title: String,
    val note: String? = null,
    val date: LocalDate,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val done: Boolean = false,
    /** 本人在 Cadence 里改过内容。写入它的应用不能再改、再删。 */
    val edited: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
    /** 旧版导入精度丢失后只剩的分钟。确认结束时间之前按当天待办处理。 */
    val unconfirmedTime: LocalTime? = null,
) {
    init {
        if (unconfirmedTime != null) {
            require(start == null && end == null) { "待确认时间不能与起止时间并存" }
            require(unconfirmedTime.second == 0 && unconfirmedTime.nano == 0) { "待确认时间必须精确到分钟" }
        }
    }

    val isTimed: Boolean get() = start != null

    val isFromApp: Boolean get() = source != SOURCE_USER

    /** 外部应用删除后可以再次使用同一个编号。 */
    fun sameRecordAs(other: PlanItem): Boolean =
        id == other.id && source == other.source && createdAt == other.createdAt

    /** 本人拿过主意的：改过内容或者勾了完成。写入它的应用只能看，不能覆盖，也不能删。 */
    val isHeldByUser: Boolean get() = edited || done

    val draft: PlanDraft get() = PlanDraft(title, note, date, start, end)

    companion object {
        const val SOURCE_USER = "user"
    }
}

/** 新建或修改一项计划时要给的内容。不合规矩就在这里报错，存进去的都是合规矩的。 */
data class PlanDraft(
    val title: String,
    val note: String? = null,
    val date: LocalDate,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
) {
    init {
        require(title.isNotBlank()) { "计划的标题不能为空" }
        require(title.length <= MAX_TITLE) { "计划的标题最多 $MAX_TITLE 字" }
        require(note == null || note.length <= MAX_NOTE) { "计划的内容最多 $MAX_NOTE 字" }
        require(date.year in MIN_YEAR..MAX_YEAR) { "计划的日期要在 $MIN_YEAR 到 $MAX_YEAR 年之间" }
        require((start == null) == (end == null)) { "开始时间和结束时间要一起给" }
        if (start != null && end != null) {
            require(start.second == 0 && start.nano == 0 && end.second == 0 && end.nano == 0) {
                "计划的开始和结束时间必须精确到分钟"
            }
            require(end.isAfter(start)) { "结束时间要晚于开始时间" }
        }
    }

    companion object {
        const val MAX_TITLE = 60
        const val MAX_NOTE = 500
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2100
    }
}
