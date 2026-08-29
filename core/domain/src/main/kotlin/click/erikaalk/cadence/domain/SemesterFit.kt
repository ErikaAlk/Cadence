package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.NormalizedSchedule

/**
 * 学期设置和课表对不对得上。
 *
 * 目前只有一件事：课表排到第几周。总周数比它小的话，那几周的课**存在但看不到**
 * ——真实课表有排到第 19 周的课，而首次启动默认 16 周，界面就只能翻到第 16 周。
 */
object SemesterFit {

    /** 课表里出现的最大周次；一门课都没有就返回 null。 */
    fun lastWeekOf(schedule: NormalizedSchedule): Int? =
        schedule.courses
            .flatMap { it.sessions }
            .mapNotNull { it.weeks.lastWeek() }
            .maxOrNull()
}
