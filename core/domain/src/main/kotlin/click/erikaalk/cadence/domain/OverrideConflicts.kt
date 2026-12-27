package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.EffectiveSession
import click.erikaalk.cadence.model.OverrideSeen
import click.erikaalk.cadence.model.SessionOverride
import java.time.DayOfWeek

/** 本地覆盖能盖住的五项。[label] 和 [DiffEngine] 报变化时写的字段名是同一套。 */
enum class OverrideField(val label: String) {
    DAY("星期"),
    PERIODS("节次"),
    WEEKS("周次"),
    LOCATION("教室"),
    TEACHER("教师"),
}

/**
 * 教务改了用户覆盖过的那一项，改成的值又和用户的覆盖值不一样：用哪个要用户自己定。
 * 定之前课表照旧按覆盖值显示。
 */
data class OverrideConflict(
    val sessionId: String,
    val field: OverrideField,
    val courseName: String,
    /** 按个人修改后的星期、节次和周次区分同一门课的多次安排。 */
    val slot: String,
    /** 用户的覆盖值，写成界面上的字。 */
    val mine: String,
    /** 教务现在的值。 */
    val remote: String,
    val sourceId: String,
    val courseId: String,
    val sourceCourseId: String?,
    val sourceSessionId: String?,
)

/**
 * 本地覆盖和教务改动的冲突。
 *
 * **不另存冲突记录**，每次从覆盖里记下的教务值（[OverrideSeen]）推出来：覆盖着的一项，
 * 教务现在的值和记下的不一样、也和覆盖值不一样，就是冲突。覆盖和记下的值都在库里，
 * 所以冲突关掉 App 再打开还在，下一次同步也不会把它冲掉；用户拿了主意（改覆盖值、选“保留我的”或“用教务的”）、
 * 这节课被同步删掉、整门课被删掉，冲突跟着没有，不会剩下一条说着过时内容的记录。
 * 教务又改回用户当初看到的值，冲突也自己消失。
 */
object OverrideConflicts {

    /**
     * 课表里全部待用户拿主意的冲突，按这节课排在哪（覆盖后的星期、节次）、课名排，同一节课里按 [OverrideField] 的顺序。
     * 隐藏的课不算：它不出现在课表、小组件和提醒里，用哪个值都不影响什么；恢复之后冲突照样在。
     */
    fun pending(sessions: List<EffectiveSession>): List<OverrideConflict> {
        val pending = mutableListOf<Pair<EffectiveSession, OverrideConflict>>()
        for (session in sessions) {
            if (session.override == null || session.course.hidden) continue
            var formattedSlot: String? = null
            for (field in OverrideField.entries) {
                val change = conflict(session, field, formattedSlot) ?: continue
                formattedSlot = change.slot
                pending += session to change
            }
        }
        if (pending.isEmpty()) return emptyList()
        // 稳定排序保留同一节课的字段顺序。
        pending.sortWith(compareBy({ it.first.dayOfWeek }, { it.first.startPeriod }, { it.second.courseName }, { it.second.sessionId }))
        return pending.map { it.second }
    }

    /**
     * 保存覆盖时，覆盖值变了的项记下用户看到的教务值，
     * 没变的项留着原来记下的（那一项要是有冲突，用户还没拿主意），不覆盖的项清空。
     */
    fun stamp(previous: SessionOverride?, next: SessionOverride, remote: CourseSession): SessionOverride =
        OverrideField.entries.fold(next.copy(seen = OverrideSeen())) { acc, field ->
            when {
                !field.isSet(next) -> acc
                previous != null && field.isSet(previous) && field.valueOf(previous) == field.valueOf(next) ->
                    acc.withSeen(field, previous.seen)
                else -> acc.withSeen(field, remote.asSeen())
            }
        }

    /**
     * 冲突里选“保留我的”：这一项记下教务现在的值，覆盖值不动，课表显示的也不变。
     * 这一项已经不覆盖了（别处先拿了主意）就原样返回。
     */
    fun keepMine(override: SessionOverride, field: OverrideField, remote: CourseSession): SessionOverride {
        if (!field.isSet(override)) return override
        val selected = if (field == OverrideField.PERIODS) override.resolvePeriods(remote) else override
        return selected.withSeen(field, remote.asSeen())
    }

    /**
     * 从别处读进来、自带 [SessionOverride.seen] 的覆盖（导入的文件）先过这一道：覆盖着星期、节次、周次却没记下当时教务的值，
     * 当场报错。不拦的话坏文件导进去之后，课表页一推冲突就报错，整张课表打不开。
     */
    fun requireSeen(override: SessionOverride): SessionOverride {
        if (OverrideField.DAY.isSet(override)) override.seen.dayOfWeek.required(OverrideField.DAY)
        if (OverrideField.PERIODS.isSet(override)) {
            override.seen.startPeriod.required(OverrideField.PERIODS)
            override.seen.endPeriod.required(OverrideField.PERIODS)
        }
        if (OverrideField.WEEKS.isSet(override)) override.seen.weeks.required(OverrideField.WEEKS)
        return override
    }

    /** 冲突里选“用教务的”：清掉这一项覆盖。清完可能一项都不剩（[SessionOverride.isEmpty]），由调用方删掉。 */
    fun useRemote(override: SessionOverride, field: OverrideField): SessionOverride {
        val cleared = override.withSeen(field, OverrideSeen())
        return when (field) {
            OverrideField.DAY -> cleared.copy(dayOfWeek = null)
            OverrideField.PERIODS -> cleared.copy(startPeriod = null, endPeriod = null)
            OverrideField.WEEKS -> cleared.copy(weeks = null)
            OverrideField.LOCATION -> cleared.copy(location = null)
            OverrideField.TEACHER -> cleared.copy(teacher = null)
        }
    }

    /** 确认时只核对选中的一项，与列表使用相同的隐藏规则和展示内容。 */
    fun isPending(session: EffectiveSession, expected: OverrideConflict): Boolean =
        !session.course.hidden && session.id == expected.sessionId && session.course.sourceId == expected.sourceId &&
            conflict(session, expected.field) == expected

    private fun conflict(s: EffectiveSession, field: OverrideField, formattedSlot: String? = null): OverrideConflict? {
        val sides = sides(s, field) ?: return null
        if (!sides.conflicting) return null
        return OverrideConflict(
            sessionId = s.id,
            field = field,
            courseName = s.course.shownName,
            slot = formattedSlot ?: slot(s.dayOfWeek, s.startPeriod, s.endPeriod, s.weeks),
            mine = sides.mineText(),
            remote = sides.remoteText(),
            sourceId = s.course.sourceId,
            courseId = s.course.id,
            sourceCourseId = s.course.sourceCourseId,
            sourceSessionId = s.session.sourceSessionId,
        )
    }

    /** 覆盖着的一项的三方：用户的值、拿主意时教务的值、教务现在的值。没覆盖这一项是 null。 */
    private fun sides(s: EffectiveSession, field: OverrideField): Sides<*>? {
        val o = s.override ?: return null
        val remote = s.session
        return when (field) {
            OverrideField.DAY -> o.dayOfWeek?.let { Sides(it, o.seen.dayOfWeek.required(field), remote.dayOfWeek, ::dayText) }
            // 「我的」取课表实际显示的整段，包含单端修改与新排课冲突的情况。
            OverrideField.PERIODS -> if (!field.isSet(o)) null else Sides(
                s.startPeriod to s.endPeriod,
                o.seen.startPeriod.required(field) to o.seen.endPeriod.required(field),
                remote.startPeriod to remote.endPeriod,
                { periodRangeText(it.first, it.second) },
            )
            OverrideField.WEEKS -> o.weeks?.let { Sides(it, o.seen.weeks.required(field), remote.weeks, WeekSetText::describe) }
            OverrideField.LOCATION -> o.location?.let { Sides(clean(it), clean(o.seen.location), clean(remote.location), ::textOrUnset) }
            OverrideField.TEACHER -> o.teacher?.let { Sides(clean(it), clean(o.seen.teacher), clean(remote.teacher), ::textOrUnset) }
        }
    }

    private class Sides<T>(val mine: T, val seen: T, val remote: T, private val text: (T) -> String) {
        /** 教务动过这一项，而且没改成用户的值。改成和覆盖值一样的话没什么可选的。 */
        val conflicting: Boolean get() = remote != seen && remote != mine

        fun mineText() = text(mine)

        fun remoteText() = text(remote)
    }

    private fun OverrideField.isSet(o: SessionOverride): Boolean = when (this) {
        OverrideField.DAY -> o.dayOfWeek != null
        OverrideField.PERIODS -> o.startPeriod != null || o.endPeriod != null
        OverrideField.WEEKS -> o.weeks != null
        OverrideField.LOCATION -> o.location != null
        OverrideField.TEACHER -> o.teacher != null
    }

    /** 覆盖值本身，用来判断用户这次改没改这一项。 */
    private fun OverrideField.valueOf(o: SessionOverride): Any? = when (this) {
        OverrideField.DAY -> o.dayOfWeek
        OverrideField.PERIODS -> o.startPeriod to o.endPeriod
        OverrideField.WEEKS -> o.weeks
        OverrideField.LOCATION -> clean(o.location)
        OverrideField.TEACHER -> clean(o.teacher)
    }

    /** 把 [source] 里这一项的值抄进 [SessionOverride.seen]，别的项不动。 */
    private fun SessionOverride.withSeen(field: OverrideField, source: OverrideSeen): SessionOverride = copy(
        seen = when (field) {
            OverrideField.DAY -> seen.copy(dayOfWeek = source.dayOfWeek)
            OverrideField.PERIODS -> seen.copy(startPeriod = source.startPeriod, endPeriod = source.endPeriod)
            OverrideField.WEEKS -> seen.copy(weeks = source.weeks)
            OverrideField.LOCATION -> seen.copy(location = source.location)
            OverrideField.TEACHER -> seen.copy(teacher = source.teacher)
        },
    )

    private fun CourseSession.asSeen() = OverrideSeen(dayOfWeek, startPeriod, endPeriod, weeks, teacher, location)

    private fun <T : Any> T?.required(field: OverrideField): T =
        checkNotNull(this) { "覆盖了" + field.label + "，却没记下当时教务的值" }

    /** 和 [DiffEngine] 一样：前后空白不算改动，空的算没填。 */
    private fun clean(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }

    private fun textOrUnset(text: String?): String = text ?: "未填"

    private fun dayText(day: DayOfWeek): String = DAY_NAMES[day.value - 1]

    private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
}
