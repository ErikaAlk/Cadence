package click.erikaalk.cadence.model

/**
 * 任意周次集合，内部是位集：第 n 位代表第 n 教学周（周次从 1 起）。
 *
 * 真实课表会出现 1-8 周、单周、双周、1-3,5,7-9 这类任意组合，
 * 所以这里不允许退化成 startWeek + endWeek。
 */
@JvmInline
value class WeekSet(val bits: Long) {

    operator fun contains(week: Int): Boolean =
        week in 1..MAX_WEEK && ((bits ushr (week - 1)) and 1L) == 1L

    private val validBits: Long get() = bits and WEEK_MASK
    val isEmpty: Boolean get() = validBits == 0L
    val isNotEmpty: Boolean get() = validBits != 0L
    val count: Int get() = validBits.countOneBits()

    fun toList(): List<Int> = buildList(count) {
        var remaining = validBits
        while (remaining != 0L) {
            add(remaining.countTrailingZeroBits() + 1)
            remaining = remaining and (remaining - 1) // 去掉刚读出的最低位
        }
    }

    fun firstWeek(): Int? = if (isEmpty) null else validBits.countTrailingZeroBits() + 1
    fun lastWeek(): Int? = if (isEmpty) null else Long.SIZE_BITS - validBits.countLeadingZeroBits()

    operator fun plus(other: WeekSet): WeekSet = WeekSet(bits or other.bits)
    operator fun minus(other: WeekSet): WeekSet = WeekSet(bits and other.bits.inv())
    infix fun intersect(other: WeekSet): WeekSet = WeekSet(bits and other.bits)

    fun withWeek(week: Int, present: Boolean): WeekSet =
        if (week !in 1..MAX_WEEK) this
        else if (present) WeekSet(bits or (1L shl (week - 1)))
        else WeekSet(bits and (1L shl (week - 1)).inv())

    /** 是否只落在单周上，且至少两个周次——只有一个周次时说「单周」没有意义。 */
    fun isOddOnly(): Boolean = count >= 2 && validBits and EVEN_WEEKS == 0L

    fun isEvenOnly(): Boolean = count >= 2 && validBits and ODD_WEEKS == 0L

    /** 连续区间压缩成 1-8,10,12-16 这种形式。 */
    fun format(): String {
        val weeks = toList()
        if (weeks.isEmpty()) return ""
        val parts = mutableListOf<String>()
        var start = weeks.first()
        var prev = start
        for (w in weeks.drop(1)) {
            if (w == prev + 1) {
                prev = w
                continue
            }
            parts += if (start == prev) "$start" else "$start-$prev"
            start = w
            prev = w
        }
        parts += if (start == prev) "$start" else "$start-$prev"
        return parts.joinToString(",")
    }

    override fun toString(): String = format()

    companion object {
        /** 位集用一个 Long，留 60 周足够——没有哪个学期上得了 60 周。 */
        const val MAX_WEEK = 60
        private const val WEEK_MASK = (1L shl MAX_WEEK) - 1

        val EMPTY = WeekSet(0L)

        fun of(weeks: Iterable<Int>): WeekSet {
            var bits = 0L
            for (w in weeks) if (w in 1..MAX_WEEK) bits = bits or (1L shl (w - 1))
            return WeekSet(bits)
        }

        fun of(vararg weeks: Int): WeekSet = of(weeks.asIterable())

        // 第 1 周对应最低位，交替取位即可得到单双周。
        private const val ODD_WEEKS = 0x5555555555555555L
        private const val EVEN_WEEKS = ODD_WEEKS shl 1

        fun range(from: Int, to: Int): WeekSet {
            val first = maxOf(from, 1)
            val last = minOf(to, MAX_WEEK)
            if (first > last) return EMPTY
            val throughLast = (1L shl last) - 1
            return WeekSet(throughLast and (-1L shl (first - 1)))
        }

        fun odd(from: Int, to: Int): WeekSet = WeekSet(range(from, to).bits and ODD_WEEKS)

        fun even(from: Int, to: Int): WeekSet = WeekSet(range(from, to).bits and EVEN_WEEKS)

        /**
         * 解析 1-8,10,12-16 这类文本。无法识别的片段直接跳过——
         * 教务系统出现脏数据时，宁可少认几周，也不要整条记录崩掉。
         */
        fun parse(text: String): WeekSet = parseParts(text.weekParts(), strict = false)

        /** 手动填写时整项校验，任意片段无效就让编辑器提示用户。 */
        fun parseInput(text: String): WeekSet = parseInput(text.weekParts())

        /** 教务已经逐项提取的周次和范围，与手动输入共用校验。 */
        fun parseInput(parts: List<String>): WeekSet = parseParts(parts, strict = true)

        private fun String.weekParts() = split(',', '，', ';', '；', '、')

        private fun parseParts(parts: List<String>, strict: Boolean): WeekSet {
            var bits = 0L
            for (raw in parts) {
                val part = raw.trim()
                val m = RANGE.matchEntire(part)
                if (m == null) {
                    val week = part.toIntOrNull()
                    if (week != null && week in 1..MAX_WEEK) bits = bits or (1L shl (week - 1))
                    else if (strict) return EMPTY
                    continue
                }
                val a = m.groupValues[1].toIntOrNull()
                val b = m.groupValues[2].toIntOrNull()
                if (a == null || b == null) {
                    if (strict) return EMPTY
                    continue
                }
                if (strict && (a !in 1..MAX_WEEK || b !in 1..MAX_WEEK)) return EMPTY
                bits = bits or range(minOf(a, b), maxOf(a, b)).bits
            }
            return WeekSet(bits)
        }

        private val RANGE = Regex("""([0-9０-９]+)[\s\p{Zs}]*[-–—－~～至][\s\p{Zs}]*([0-9０-９]+)""")
    }
}
