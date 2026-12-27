package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.NormalizedSchedule
import click.erikaalk.cadence.model.WeekSet

/**
 * 学期设置和课表对不对得上。
 *
 * 目前只有一件事：课表排到第几周。总周数比它小的话，那几周的课**存在但看不到**
 * ——真实课表有排到第 19 周的课，而首次启动默认 16 周，界面就只能翻到第 16 周。
 */
object SemesterFit {

    /** 合并所有排课的周次，只计算一次末周。没有有效周次时返回 null。 */
    fun lastWeekOf(schedule: NormalizedSchedule): Int? {
        var weeks = WeekSet.EMPTY
        for (course in schedule.courses) {
            for (session in course.sessions) weeks += session.weeks
        }
        return weeks.lastWeek()
    }
}
