package click.erikaalk.cadence.domain

import click.erikaalk.cadence.model.PartnerSchedule
import click.erikaalk.cadence.model.PartnerSession
import click.erikaalk.cadence.model.Schedule
import click.erikaalk.cadence.model.WeekSet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 轻屿课表（mikcb）的交换格式。情侣课表两边就靠它对话。
 *
 * 事实来源是 mikcb 仓库的 `lib/services/transfer_package.dart` 与
 * `lib/services/data_transfer_service.dart`（2026-08-31 实读），**不是猜的**。
 * 几条必须守住：
 *
 * - 顶层 `app` 必须是 `mikcb`、`schemaVersion` 必须是 1，否则对方直接
 *   `unrecognized_mikcb_data_file`。
 * - `settings` 必须存在且是对象。对方拉课表走 `parseBackupJson`，
 *   它对列表宽容、对 settings 不宽容。
 * - **不能带 `backupType: "full"`**，那会被当成整包备份，情侣导入直接拒收
 *   （`partner_import_requires_single_profile`）。
 * - 八个列表键全给上（空数组也算）。这样对方从文件手动导入时走的
 *   `TransferPackage.decode` 也认——那条路少一个键就整包拒收。
 * - `settings.semesterStartDate` 是**毫秒时间戳**，不是 ISO 字符串。
 * - 周次以 `customWeeks` 为准：对方的 `Course.isInWeek` 只要它非空就完全忽略
 *   startWeek/endWeek/单双周。所以任意周次集合能无损过去。
 * - `teacher` / `location` / `startTime` / `endTime` 在对方是非空 String，
 *   给 null 会让那条课解析失败，没有就给空串。
 */
object MikcbFormat {

    const val APP_ID = "mikcb"
    const val SCHEMA_VERSION = 1

    /** 对方没写名字时的显示名，跟轻屿课表自己的默认值一致。 */
    const val DEFAULT_PARTNER_NAME = "TA的课表"

    // ── 导出：我的课表 → 轻屿课表能读的包 ────────────────────

    /**
     * [profileName] 是对方在他手机上看到的名字。
     * [zone] 只为让测试可控，正常调用不用传。
     */
    fun encode(
        schedule: Schedule,
        profileName: String,
        exportedAt: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val semester = schedule.semester
        val periods = schedule.defaultPeriods
        val currentWeek = semester
            ?.let { ActiveSessionResolver(schedule).teachingWeekOf(exportedAt.atZone(zone).toLocalDate()) }
            ?: 1
        val semesterStartMillis =
            semester?.firstMonday?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

        val root = buildJsonObject {
            put("app", APP_ID)
            put("packageType", "transfer")
            put("schemaVersion", SCHEMA_VERSION)
            put("packageId", "cadence-" + exportedAt.toEpochMilli())
            put("scope", "current_timetable")
            put("channel", "cloud")
            put("exportedAt", exportedAt.toString())
            put("profileName", profileName)
            put("currentWeek", currentWeek.coerceIn(1, 30))

            putJsonObject("settings") {
                putJsonArray("sections") {
                    // 对方按**数组下标**当节次号，所以必须从第 1 节起连续铺满。
                    // 中间缺号时拿上一节的结束时间垫一格：宁可那一格看着怪，
                    // 也不要让后面每一节都错位一格。
                    var last = periods.startOf(1) ?: LocalTime.of(8, 0)
                    for (n in 1..periods.maxPeriod) {
                        val start = periods.startOf(n) ?: last
                        val end = periods.endOf(n) ?: start
                        addJsonObject {
                            put("startTime", hhmm(start))
                            put("endTime", hhmm(end))
                        }
                        last = end
                    }
                }
                put("semesterWeekCount", semester?.totalWeeks ?: 20)
                if (semesterStartMillis != null) put("semesterStartDate", semesterStartMillis)
            }

            putJsonArray("courses") {
                for (s in schedule.sessions) {
                    // 隐藏的课不参与任何计算，也就不该出现在对方手机上
                    if (s.course.hidden || s.weeks.isEmpty) continue
                    val p = schedule.periodsFor(s)
                    val start = p.startOf(s.startPeriod) ?: periods.startOf(s.startPeriod) ?: continue
                    val end = p.endOf(s.endPeriod) ?: periods.endOf(s.endPeriod) ?: continue
                    addJsonObject {
                        put("id", s.id)
                        put("name", s.course.shownName)
                        put("teacher", s.teacher.orEmpty())
                        put("location", s.location.orEmpty())
                        put("dayOfWeek", s.dayOfWeek.value)
                        put("startSection", s.startPeriod)
                        put("endSection", s.endPeriod)
                        put("startTime", hhmm(start))
                        put("endTime", hhmm(end))
                        put("startWeek", s.weeks.firstWeek() ?: 1)
                        put("endWeek", s.weeks.lastWeek() ?: 1)
                        put("isOddWeek", s.weeks.isOddOnly())
                        put("isEvenWeek", s.weeks.isEvenOnly())
                        putJsonArray("customWeeks") { s.weeks.toList().forEach { add(it) } }
                    }
                }
            }

            // 这几样 Cadence 没有，但键必须在——少一个，对方从文件导入就整包拒收
            for (key in EMPTY_LISTS) put(key, JsonArray(emptyList()))
        }
        return PRETTY.encodeToString(JsonElement.serializer(), root)
    }

    // ── 导入：TA 的包 → PartnerSchedule ─────────────────────

    /** 认不出来就抛 [IllegalArgumentException]，消息本身就是给用户看的那句话。 */
    fun decode(text: String, zone: ZoneId = ZoneId.systemDefault()): PartnerSchedule {
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw IllegalArgumentException("这不是一份课表文件")
        require(root.str("app") == APP_ID && root.prim("schemaVersion")?.content?.toIntOrNull() == SCHEMA_VERSION) {
            "这不是轻屿课表的课表文件"
        }
        // 整包备份里有多份课表，取哪一份都是猜——轻屿课表自己也拒收
        require(root.str("backupType") != "full") { "这是整包备份，请让 TA 分享单份课表" }

        val settings = root["settings"] as? JsonObject ?: throw IllegalArgumentException("课表设置缺失或损坏")
        val firstMonday = settings.long("semesterStartDate")
            ?.let { TeachingWeeks.mondayOf(Instant.ofEpochMilli(it).atZone(zone).toLocalDate()) }

        val courses = root["courses"] as? JsonArray ?: throw IllegalArgumentException("课程列表缺失或损坏")
        val sessions = courses.mapNotNull { (it as? JsonObject)?.toPartnerSession() }
        require(courses.isEmpty() || sessions.isNotEmpty()) { "文件中的课程都无法读取" }

        return PartnerSchedule(
            name = root.str("profileName")?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_PARTNER_NAME,
            firstMonday = firstMonday,
            totalWeeks = settings.int("semesterWeekCount") ?: DEFAULT_TOTAL_WEEKS,
            sessions = sessions,
        )
    }

    /**
     * 一条课解析不出来就跳过这一条，别让整份课表崩掉——
     * 和 [WeekSet.parse] 一个态度：宁可少一节，不要一片空白。
     */
    private fun JsonObject.toPartnerSession(): PartnerSession? {
        val name = str("name")?.trim().orEmpty()
        if (name.isEmpty()) return null
        val start = parseTime(str("startTime")) ?: return null
        val end = parseTime(str("endTime")) ?: return null
        val day = int("dayOfWeek")?.takeIf { it in 1..7 } ?: return null
        if (!end.isAfter(start)) return null
        return PartnerSession(
            id = str("id")?.takeIf { it.isNotBlank() } ?: (name + "@" + day + "@" + start),
            name = name,
            teacher = str("teacher")?.trim()?.takeIf { it.isNotEmpty() },
            location = str("location")?.trim()?.takeIf { it.isNotEmpty() },
            dayOfWeek = DayOfWeek.of(day),
            startTime = start,
            endTime = end,
            weeks = weeks(),
        )
    }

    /**
     * 复刻对方 `Course.isInWeek` 的优先级：`customWeeks` 非空就只认它，
     * 否则才是 startWeek..endWeek 加单双周过滤；最后扣掉停课周。
     * 顺序反了会让"某一周单独停课"的课照常显示。
     */
    private fun JsonObject.weeks(): WeekSet {
        val custom = intList("customWeeks")
        val base = if (custom.isNotEmpty()) {
            WeekSet.of(custom)
        } else {
            val from = int("startWeek") ?: 1
            val to = int("endWeek") ?: 16
            when {
                bool("isOddWeek") == true -> WeekSet.odd(from, to)
                bool("isEvenWeek") == true -> WeekSet.even(from, to)
                else -> WeekSet.range(from, to)
            }
        }
        return base - WeekSet.of(intList("suspendedWeeks"))
    }

    // ── 小工具 ──────────────────────────────────────────────

    /** 对方没写总周数时的兜底，跟轻屿课表自己的默认值一致。 */
    private const val DEFAULT_TOTAL_WEEKS = 20

    private val PRETTY = Json { prettyPrint = true }

    private val EMPTY_LISTS = listOf(
        "tasks", "scheduleItems", "exams",
        "timeSchemes", "scheduleDateRules", "locationTimeGroups", "profiles",
    )

    private fun hhmm(t: LocalTime): String =
        t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    /** 只认 H:mm / HH:mm，后面多出来的秒直接忽略。 */
    private fun parseTime(raw: String?): LocalTime? {
        val parts = raw?.trim()?.split(':') ?: return null
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return LocalTime.of(h, m)
    }

    private fun JsonObject.prim(key: String): JsonPrimitive? =
        (this[key] as? JsonPrimitive)?.takeIf { it !== JsonNull }

    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? = prim(key)?.content?.toDoubleOrNull()?.toInt()

    private fun JsonObject.long(key: String): Long? = prim(key)?.content?.toDoubleOrNull()?.toLong()

    private fun JsonObject.bool(key: String): Boolean? = prim(key)?.content?.toBooleanStrictOrNull()

    private fun JsonObject.intList(key: String): List<Int> =
        (this[key] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
