package click.erikaalk.cadence.domain

/**
 * 课名在**网格里**的简称。「习近平新时代中国特色社会主义思想概论」占满一格还写不下，
 * 而它在课表上要回答的只是「这节是哪门课」。
 *
 * 只在课表格子里用。详情页、提醒、流体云仍然写全名——那几处不缺地方，
 * 而简称是给一眼扫的，不是给"这门课到底是什么"用的。
 */
object CourseAbbrev {

    /**
     * 前缀 → 简称。**只换开头那一段**，括号外的限定（B、1、上）原样留着——
     * 「高数B」和「高数」是两门不同的课，连这个也砍掉就变成同名的两块了。
     *
     * 长的排前面：先按前缀长度倒序匹配，不然「大学英语」会把「大学英语视听说」也吃掉。
     */
    private val PREFIXES: List<Pair<String, String>> = listOf(
        "习近平新时代中国特色社会主义思想概论" to "习概",
        "毛泽东思想和中国特色社会主义理论体系概论" to "毛概",
        "马克思主义基本原理" to "马原",
        "中国近现代史纲要" to "近代史",
        "思想道德与法治" to "思修",
        "思想道德修养与法律基础" to "思修",
        "大学生职业生涯发展与规划" to "职业规划",
        "大学生心理健康教育" to "心理健康",
        "大学计算机基础" to "计算机基础",
        "概率论与数理统计" to "概率统计",
        "C语言与安全编程" to "C语言",
        "数据结构与算法" to "数据结构",
        "大学英语视听说" to "英语视听说",
        "高等数学" to "高数",
        "线性代数" to "线代",
        "大学物理" to "大物",
        "大学英语" to "大英",
        "体育基础" to "体育",
        "离散数学" to "离散",
        "军事理论" to "军理",
        "中国共产党历史" to "党史",
    ).sortedByDescending { it.first.length }

    /** 括号里的内容。课名里是「（专创）」「（兰大版）」，地点里是「（智慧黑板）」，都不是名字。 */
    private val PARENS = Regex("[（(][^）)]*[）)]")

    /** 课名：先去括号，再查表。认识就换，不认识原样返回——猜着缩只会缩出两门同名的课。 */
    fun of(name: String): String {
        val trimmed = withoutParens(name)
        val hit = PREFIXES.firstOrNull { trimmed.startsWith(it.first) } ?: return trimmed
        return hit.second + trimmed.removePrefix(hit.first)
    }

    /** 地点：只去括号，不查表。 */
    fun place(location: String): String = withoutParens(location)

    /**
     * 去掉括号和里面的内容。整串都在括号里（或去完就空了）时原样返回——
     * 宁可长，也不能把一格写成空的。
     *
     * ponytail: 括号里真有信息的地点（「天山堂（A501）」这种写法）会连房间号一起丢。
     * 兰大教务里没这么写过，真遇上了再加白名单。
     */
    private fun withoutParens(text: String): String {
        val stripped = PARENS.replace(text, "").trim()
        return stripped.ifBlank { text.trim() }
    }
}
