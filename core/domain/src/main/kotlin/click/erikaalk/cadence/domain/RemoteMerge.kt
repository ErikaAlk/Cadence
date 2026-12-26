package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.Course
import click.erikaalk.cadence.model.CourseSession
import click.erikaalk.cadence.model.NormalizedCourse
import click.erikaalk.cadence.model.NormalizedSession

/**
 * 把远端数据合进本地记录。
 *
 * **这是 remote-owned / user-owned 分界线的唯一实现**（设计需求 §22）。
 * 同步链路上任何"把远端值写进本地"的动作都必须过这里，
 * 这样"用户改过的东西不会被同步覆盖"就只有一处需要保证、也只有一处需要测。
 */
object RemoteMerge {

    /**
     * 课程同步更新教务名称和有效编号。
     * displayName / colorIndex / note / hidden 是用户的，原样保留。
     */
    fun mergeCourse(local: Course, remote: NormalizedCourse, updatedAt: java.time.Instant): Course =
        local.copy(
            officialName = remote.officialName,
            sourceCourseId = remote.sourceCourseId?.takeIf { it.isNotBlank() } ?: local.sourceCourseId,
            updatedAt = updatedAt,
            // ↓ 显式列出来，是为了让"这几项不许动"在代码里看得见
            displayName = local.displayName,
            colorIndex = local.colorIndex,
            note = local.note,
            hidden = local.hidden,
        )

    /**
     * 排课：时间地点教师周次都是远端的。
     * 用户想改这些走 SessionOverride，覆盖叠在结果之上，这里不碰它。
     */
    fun mergeSession(local: CourseSession, remote: NormalizedSession): CourseSession =
        local.copy(
            sourceSessionId = remote.sourceSessionId?.takeIf { it.isNotBlank() } ?: local.sourceSessionId,
            dayOfWeek = remote.dayOfWeek,
            startPeriod = remote.startPeriod,
            endPeriod = remote.endPeriod,
            weeks = remote.weeks,
            teacher = remote.teacher,
            location = remote.location,
        )
}
