package click.erikaalk.cadence.provider.lzu

import click.erikaalk.cadence.model.DayAdjustment
import java.time.LocalDate

/**
 * 兰州大学校历里的放假与调休。教务课表按「第几周星期几」排，调休不会跟着改，
 * 所以这张表得自己维护。
 *
 * 事实来源：教务处《兰州大学2026-2027学年校历》（2026-07-17 发布，
 * https://jwc.lzu.edu.cn/jiaowufuwu/xiaolianpai/2026/0717/334905.html），「节假日安排」原文：
 * - 中秋节：9月25日（周五）至27日（周日）放假，共3天。
 * - 国庆节：10月1日（周四）至7日（周三）放假调休，共7天。9月20日（周日）、
 *   10月10日（周六）上班，分别安排10月6日（周二）、10月7日（周三）的课程。
 *
 * 校历只写了第一学期这两项。元旦和第二学期（清明、劳动节、端午）要等国务院
 * 2027 年放假安排出来（往年 11 月前后）再补；元旦 1 月 1 日放假是
 * 《全国年节及纪念日放假办法》定死的，先列上。
 */
object LzuCalendar {

    val adjustments: List<DayAdjustment> =
        makeUp(date(2026, 9, 20), classesOf = date(2026, 10, 6)) +
            holiday("中秋", date(2026, 9, 25), date(2026, 9, 27)) +
            holiday("国庆", date(2026, 10, 1), date(2026, 10, 7)) +
            makeUp(date(2026, 10, 10), classesOf = date(2026, 10, 7)) +
            holiday("元旦", date(2027, 1, 1), date(2027, 1, 1))

    private fun holiday(label: String, first: LocalDate, last: LocalDate): List<DayAdjustment> =
        first.datesUntil(last.plusDays(1)).map { DayAdjustment(it, null, label) }.toList()

    private fun makeUp(date: LocalDate, classesOf: LocalDate) = listOf(DayAdjustment(date, classesOf, "调休"))

    private fun date(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)
}
