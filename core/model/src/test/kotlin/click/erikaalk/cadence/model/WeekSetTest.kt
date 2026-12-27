package click.erikaalk.cadence.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekSetTest {
    @Test
    fun `所有教学周范围都保留区间边界和单双周`() {
        val boundaries = (-1..WeekSet.MAX_WEEK + 1).toList() + listOf(Int.MIN_VALUE, Int.MAX_VALUE)
        for (from in boundaries) for (to in boundaries) {
            val included = (1..WeekSet.MAX_WEEK).filter { it in from..to }
            assertEquals(included, WeekSet.range(from, to).toList())
            assertEquals(included.filter { it % 2 == 1 }, WeekSet.odd(from, to).toList())
            assertEquals(included.filter { it % 2 == 0 }, WeekSet.even(from, to).toList())
        }
    }

    @Test
    fun `周次数量及首尾周只统计支持范围内的位`() {
        val unused = WeekSet(Long.MIN_VALUE or (1L shl WeekSet.MAX_WEEK))
        assertTrue(unused.isEmpty)
        assertFalse(unused.isNotEmpty)
        assertEquals(0, unused.count)
        assertEquals(null, unused.firstWeek())
        assertEquals(null, unused.lastWeek())
        for (week in 1..WeekSet.MAX_WEEK) {
            val weeks = unused + WeekSet.of(week, WeekSet.MAX_WEEK)
            assertEquals(week, weeks.firstWeek())
            assertEquals(WeekSet.MAX_WEEK, weeks.lastWeek())
            assertEquals(weeks.toList().size, weeks.count)
        }
    }

    @Test
    fun `粘贴全角周次与中文分隔符后仍校验完整范围`() {
        for (text in listOf("１～３、５", "１　至　３，５", "1—3；５", "１－３、5", "１ - ３，５")) {
            assertEquals(text, WeekSet.of(1, 2, 3, 5), WeekSet.parseInput(text))
        }
        for (text in listOf("１～３、、５", "０－３", "５９～６１", "１——３", "１至")) {
            assertEquals(text, WeekSet.EMPTY, WeekSet.parseInput(text))
        }
    }

    @Test
    fun `手动输入拒绝部分无效和越界的周次`() {
        for (text in listOf("2,abc", "2,,4", "3,61", "0-3", "58-61", "2,3-999999999999")) {
            assertEquals(text, WeekSet.EMPTY, WeekSet.parseInput(text))
        }
        assertEquals(WeekSet.of(1, 2, 3, 60), WeekSet.parseInput(" 3至1，60 "))
        assertEquals(WeekSet.of(58, 59, 60), WeekSet.parse("58-61,abc"))
    }


    @Test
    fun `每周`() {
        val w = WeekSet.range(1, 16)
        assertEquals(16, w.count)
        assertTrue(1 in w)
        assertTrue(16 in w)
        assertFalse(17 in w)
        assertEquals("1-16", w.format())
    }

    @Test
    fun `单周`() {
        val w = WeekSet.odd(1, 16)
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), w.toList())
        assertTrue(w.isOddOnly())
        assertFalse(w.isEvenOnly())
    }

    @Test
    fun `双周`() {
        val w = WeekSet.even(1, 16)
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), w.toList())
        assertTrue(w.isEvenOnly())
    }

    @Test
    fun `不连续周次`() {
        val w = WeekSet.of(1, 2, 3, 5, 7, 9, 11)
        assertEquals("1-3,5,7,9,11", w.format())
        assertTrue(5 in w)
        assertFalse(6 in w)
    }

    @Test
    fun `解析区间与散点`() {
        assertEquals(WeekSet.of(1, 2, 3, 5, 7, 8, 9), WeekSet.parse("1-3,5,7-9"))
        assertEquals(WeekSet.range(1, 16), WeekSet.parse("1-16"))
        assertEquals(WeekSet.of(3), WeekSet.parse("3"))
    }

    @Test
    fun `解析容忍中文标点与波浪线`() {
        assertEquals(WeekSet.of(1, 2, 3, 8), WeekSet.parse("1~3，8"))
        assertEquals(WeekSet.of(1, 2, 3), WeekSet.parse("1至3"))
        assertEquals(WeekSet.of(2, 4), WeekSet.parse(" 2 , 4 "))
    }

    @Test
    fun `解析时跳过垃圾片段而不是整条丢掉`() {
        assertEquals(WeekSet.of(1, 2, 5), WeekSet.parse("1-2,abc,5"))
        assertEquals(WeekSet.EMPTY, WeekSet.parse("完全看不懂"))
    }

    @Test
    fun `倒着写的区间也能解析`() {
        assertEquals(WeekSet.range(3, 6), WeekSet.parse("6-3"))
    }

    @Test
    fun `超出上限的周次被忽略而不是崩掉`() {
        val w = WeekSet.parse("1," + (WeekSet.MAX_WEEK + 5))
        assertEquals(listOf(1), w.toList())
    }

    @Test
    fun `format 与 parse 互为逆运算`() {
        listOf(
            WeekSet.range(1, 16),
            WeekSet.odd(1, 15),
            WeekSet.of(1, 2, 3, 5, 7, 8, 9),
            WeekSet.of(12),
        ).forEach { assertEquals(it, WeekSet.parse(it.format())) }
    }

    @Test
    fun `导出单双周标记忽略范围外的位且允许不连续周次`() {
        val unused = WeekSet(Long.MIN_VALUE or (1L shl WeekSet.MAX_WEEK))
        val odds = unused + WeekSet.of(1, 7, 59)
        val evens = unused + WeekSet.of(2, 8, 60)
        assertTrue(odds.isOddOnly())
        assertTrue(evens.isEvenOnly())
        assertFalse((odds + evens).isOddOnly())
        assertFalse((odds + evens).isEvenOnly())
        assertFalse((unused + WeekSet.of(1)).isOddOnly())
        assertFalse((unused + WeekSet.of(60)).isEvenOnly())
    }

    @Test
    fun `单个周次不算单周或双周`() {
        assertFalse(WeekSet.of(3).isOddOnly())
        assertFalse(WeekSet.of(4).isEvenOnly())
    }

    @Test
    fun `集合运算`() {
        val a = WeekSet.range(1, 8)
        val b = WeekSet.range(5, 12)
        assertEquals(WeekSet.range(1, 12), a + b)
        assertEquals(WeekSet.range(5, 8), a intersect b)
        assertEquals(WeekSet.range(1, 4), a - b)
        assertEquals(WeekSet.of(1, 2, 3, 4, 9), WeekSet.range(1, 4).withWeek(9, true))
        assertEquals(WeekSet.of(1, 2, 4), WeekSet.range(1, 4).withWeek(3, false))
    }

    @Test
    fun `空集合`() {
        assertTrue(WeekSet.EMPTY.isEmpty)
        assertEquals("", WeekSet.EMPTY.format())
        assertFalse(1 in WeekSet.EMPTY)
    }
}
