package click.erikaalk.cadence.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class CourseAbbrevTest {

    @Test
    fun `长课名换成简称`() {
        assertEquals("习概", CourseAbbrev.of("习近平新时代中国特色社会主义思想概论"))
        assertEquals("职业规划", CourseAbbrev.of("大学生职业生涯发展与规划"))
    }

    @Test
    fun `括号里的内容整段去掉，括号外的限定留着`() {
        // B 是课名的一部分，去掉就和另一门「高数」撞名了；「（上）」「（兰大版）」不是
        assertEquals("高数B", CourseAbbrev.of("高等数学B（上）"))
        assertEquals("高数", CourseAbbrev.of("高等数学（兰大版）(1)"))
        assertEquals("C语言", CourseAbbrev.of("C语言与安全编程（专创）"))
    }

    @Test
    fun `地点也去括号`() {
        assertEquals("1H-208", CourseAbbrev.place("1H-208（智慧黑板）"))
        assertEquals("天山堂A501", CourseAbbrev.place("天山堂A501"))
    }

    @Test
    fun `整串都在括号里时原样留着，别写出一个空格子`() {
        assertEquals("（待定）", CourseAbbrev.of("（待定）"))
    }

    @Test
    fun `长前缀先匹配，别被短的吃掉`() {
        assertEquals("英语视听说", CourseAbbrev.of("大学英语视听说"))
        assertEquals("大英1", CourseAbbrev.of("大学英语1"))
    }

    @Test
    fun `不认识的原样返回`() {
        assertEquals("有机化学实验", CourseAbbrev.of("有机化学实验"))
    }

    @Test
    fun `换过一次再换还是它自己`() {
        assertEquals("习概", CourseAbbrev.of(CourseAbbrev.of("习近平新时代中国特色社会主义思想概论")))
    }
}
