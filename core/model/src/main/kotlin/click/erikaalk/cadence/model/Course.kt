package click.erikaalk.cadence.model

import java.time.DayOfWeek
import java.time.Instant

/**
 * 课程本身。注意区分 [officialName]（教务给的，remote-owned）
 * 与 [displayName]（用户自己起的，user-owned，同步永不覆盖）。
 */
data class Course(
    val id: String,
    val sourceId: String,
    /** 教务系统里的稳定 ID；没有就是 null，匹配时退化到按名字。 */
    val sourceCourseId: String?,
    val officialName: String,
    // ↓ 以下四项 user-owned，任何同步路径都不许写
    val displayName: String? = null,
    val colorIndex: Int = 0,
    val note: String? = null,
    val hidden: Boolean = false,
    val createdAt: Instant = Instant.EPOCH,
    val updatedAt: Instant = Instant.EPOCH,
) {
    /** 界面上显示的名字。 */
    val shownName: String get() = displayName?.takeIf { it.isNotBlank() } ?: officialName

    val isManual: Boolean get() = sourceId == SOURCE_MANUAL

    /**
     * 颜色分配与跨次同步匹配用的稳定键。
     * 有远端 ID 就用远端 ID —— 课名改了颜色也不该跟着变。
     */
    val stableKey: String
        get() = if (!sourceCourseId.isNullOrBlank()) "$sourceId#$sourceCourseId"
        else "$sourceId#name:$officialName"

    companion object {
        const val SOURCE_MANUAL = "manual"
    }
}

/**
 * 一门课的一次具体上课安排。除 [note] 外全部 remote-owned；
 * 用户要改时间地点走 [SessionOverride]，不直接改这里。
 */
data class CourseSession(
    val id: String,
    val courseId: String,
    val sourceSessionId: String?,
    val dayOfWeek: DayOfWeek,
    val startPeriod: Int,
    val endPeriod: Int,
    val weeks: WeekSet,
    val teacher: String? = null,
    val location: String? = null,
    val note: String? = null,
)

/**
 * 本地覆盖。字段为 null 表示这一项不覆盖，用远端原值。
 * 同步只更新远端原值，不动这里。
 */
data class SessionOverride(
    val sessionId: String,
    val dayOfWeek: DayOfWeek? = null,
    val startPeriod: Int? = null,
    val endPeriod: Int? = null,
    val weeks: WeekSet? = null,
    val teacher: String? = null,
    val location: String? = null,
    val seen: OverrideSeen = OverrideSeen(),
) {
    /** 一项都不覆盖。[seen] 不算：没有覆盖值，记下的教务值也就没有用处。 */
    val isEmpty: Boolean
        get() = dayOfWeek == null && startPeriod == null && endPeriod == null &&
            weeks == null && teacher == null && location == null

    /** 只改过一端时，若新排课使起止倒置，仍按本人上次确认的完整节次显示。 */
    fun resolvePeriods(remote: CourseSession): SessionOverride = when {
        startPeriod != null && endPeriod == null && startPeriod > remote.endPeriod ->
            copy(endPeriod = checkNotNull(seen.endPeriod))
        endPeriod != null && startPeriod == null && endPeriod < remote.startPeriod ->
            copy(startPeriod = checkNotNull(seen.startPeriod))
        else -> this
    }
}

/**
 * 用户就覆盖的某一项拿主意那一刻，教务那边这一项的值：改了这一项的覆盖值、或者在冲突里选“保留我的”时记下。
 * 教务之后把这一项改得和它不一样（也和覆盖值不一样），就是要用户再拿一次主意的冲突，见 `OverrideConflicts`。
 *
 * 没覆盖的项这里是 null。覆盖着的项，星期、节次、周次一定有值；教室、教师是 null 表示教务那边当时没填。
 */
data class OverrideSeen(
    val dayOfWeek: DayOfWeek? = null,
    val startPeriod: Int? = null,
    val endPeriod: Int? = null,
    val weeks: WeekSet? = null,
    val teacher: String? = null,
    val location: String? = null,
)

/**
 * Remote Session + Local Override 之后的最终形态。
 * UI / Widget / 提醒只认这个，不直接读 [CourseSession]。
 */
data class EffectiveSession(
    val session: CourseSession,
    val course: Course,
    val override: SessionOverride? = null,
) {
    private val periods = override?.resolvePeriods(session)
    val id: String get() = session.id
    val dayOfWeek: DayOfWeek get() = override?.dayOfWeek ?: session.dayOfWeek
    val startPeriod: Int get() = periods?.startPeriod ?: session.startPeriod
    val endPeriod: Int get() = periods?.endPeriod ?: session.endPeriod
    val weeks: WeekSet get() = override?.weeks ?: session.weeks
    val teacher: String? get() = override?.teacher ?: session.teacher
    val location: String? get() = override?.location ?: session.location
    val note: String? get() = session.note

    val isOverridden: Boolean get() = override != null && !override.isEmpty
    val periodCount: Int get() = endPeriod - startPeriod + 1
}
