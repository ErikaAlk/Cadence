package click.erikaalk.cadence.domain

/**
 * 课程颜色分配。要求是稳定：同一门课再次同步不能换色。
 *
 * 用 FNV-1a 而不是 String.hashCode()，是为了把分配结果钉死成一个
 * 与 JVM 实现无关、可以写进测试的确定值。
 */
object CoursePalette {

    /** 色板大小，与 designsystem 里的课程色一一对应，改一个必须改另一个。 */
    const val SIZE = 11

    fun indexFor(stableKey: String): Int = (fnv1a32(stableKey) % SIZE.toUInt()).toInt()

    /**
     * 新课程入库时分配颜色：从 hash 落点开始，往后找第一个还没被用掉的颜色。
     *
     * 只在**插入那一刻**跑一次，结果写进数据库，之后同步永远不再动它——
     * 所以这不违反"同步不能换色"，只是让一门新课不至于跟已有的课撞色。
     * 色板用满了就回到 hash 落点，允许重复。
     */
    fun assign(stableKey: String, used: Set<Int>): Int {
        val start = indexFor(stableKey)
        if (used.size >= SIZE) return start
        for (offset in 0 until SIZE) {
            val candidate = (start + offset) % SIZE
            if (candidate !in used) return candidate
        }
        return start
    }

    private fun fnv1a32(s: String): UInt {
        var hash = 2166136261u
        for (b in s.encodeToByteArray()) {
            hash = hash xor (b.toInt() and 0xFF).toUInt()
            hash *= 16777619u
        }
        return hash
    }
}
