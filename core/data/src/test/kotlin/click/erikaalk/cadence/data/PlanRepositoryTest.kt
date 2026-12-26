package click.erikaalk.cadence.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import click.erikaalk.cadence.data.db.CadenceDatabase
import click.erikaalk.cadence.domain.PLAN_ORDER
import click.erikaalk.cadence.model.PlanDraft
import click.erikaalk.cadence.model.PlanItem
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 计划怎么存，本人的决定别的应用盖不掉。真的 SQLite。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanRepositoryTest {

    private lateinit var db: CadenceDatabase
    private lateinit var plans: PlanRepository

    private val app = "io.github.nanomuse.app"
    private val appName = "nanoMuse"
    private val monday = LocalDate.of(2026, 11, 9)
    private val evening = PlanDraft("复习高数", "第三章习题", monday, LocalTime.of(19, 0), LocalTime.of(20, 30))
    private val id = PlanRepository.externalId(app, "p1")

    @BeforeTest
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CadenceDatabase::class.java).build()
        plans = PlanRepository(db)
    }

    @AfterTest
    fun tearDown() = db.close()

    private suspend fun all() = plans.observeAll().first()
    private suspend fun item() = all().single { it.id == id }
    private suspend fun write(vararg writes: PlanWrite) = plans.applyFromApp(app, appName, writes.toList())

    @Test
    fun `别的应用写入的计划记下来源，同一个 ID 再写一遍就是改`() = runTest {
        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Put("p1", evening)))
        val first = item()
        assertEquals(app, first.source)
        assertEquals(appName, first.sourceName)
        assertEquals(LocalTime.of(19, 0), first.start)
        assertEquals(LocalTime.of(20, 30), first.end)
        assertEquals("第三章习题", first.note)
        assertFalse(first.done)
        assertFalse(first.edited)

        val moved = evening.copy(start = LocalTime.of(20, 0), end = LocalTime.of(21, 0))
        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Put("p1", moved)))

        assertEquals(1, all().size)
        assertEquals(LocalTime.of(20, 0), item().start)
        assertEquals(first.createdAt, item().createdAt)
    }

    @Test
    fun `旧面板不能修改勾选或删除同编号的新计划`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val opened = item()
        val replacement = PlanDraft("准备实验", null, monday.plusDays(2))
        write(PlanWrite.Remove("p1"), PlanWrite.Put("p1", replacement))
        val fresh = item()
        assertTrue(fresh.createdAt > opened.createdAt)

        plans.edit(opened, evening.copy(note = "第四章"))
        assertEquals(fresh, item())
        plans.setDone(opened, true)
        assertEquals(fresh, item())
        plans.delete(opened)
        assertEquals(fresh, item())
    }

    @Test
    fun `打开面板后外部改期直接保存保留新日期和编辑权限`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val opened = item()
        val moved = evening.copy(date = monday.plusDays(1))
        write(PlanWrite.Put("p1", moved))
        plans.edit(opened, evening)
        assertEquals(moved, item().draft)
        assertFalse(item().edited)
    }

    @Test
    fun `本人和应用同时改到同一天时保留本人的修改决定`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val opened = item()
        val rescheduled = evening.copy(date = monday.plusDays(2))
        write(PlanWrite.Put("p1", rescheduled))
        plans.edit(opened, rescheduled)

        assertTrue(item().edited)
        assertEquals(listOf(PlanWriteOutcome.KEPT_BY_USER), write(PlanWrite.Remove("p1")))
        assertEquals(rescheduled, item().draft)
    }

    @Test
    fun `计划改期后过期的删除确认无效`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val opened = item()
        val moved = evening.copy(date = monday.plusDays(1))
        write(PlanWrite.Put("p1", moved))
        plans.delete(opened)
        assertEquals(moved, item().draft)
    }

    @Test
    fun `只修改备注时保留外部更新的时间和标题`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val opened = item()
        val moved = PlanDraft("今天复习", null, monday.plusDays(1))
        write(PlanWrite.Put("p1", moved))
        plans.edit(opened, evening.copy(note = "第四章"))
        assertEquals(moved.copy(note = "第四章"), item().draft)
        assertTrue(item().edited)
    }

    @Test
    fun `外部应用回写待办时保留旧计划待确认的分钟`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val stored = checkNotNull(db.plans().byId(id)).copy(endMinute = 19 * 60)
        db.plans().upsert(listOf(stored))
        val todo = item().draft
        assertNull(todo.start)
        assertNull(todo.end)
        write(PlanWrite.Put("p1", todo, updateOnly = true))
        assertEquals(stored, db.plans().byId(id))

        write(PlanWrite.Put("p1", todo.copy(note = "第四章"), updateOnly = true))
        assertEquals(evening.start, item().unconfirmedTime)
        assertEquals("第四章", item().note)
        write(PlanWrite.Put("p1", evening, updateOnly = true))
        assertEquals(evening, item().draft)
        assertNull(item().unconfirmedTime)
    }

    @Test
    fun `本人将旧版起止分钟相同的安排改为待办`() = runTest {
        write(PlanWrite.Put("p1", evening))
        db.plans().upsert(listOf(checkNotNull(db.plans().byId(id)).copy(endMinute = 19 * 60)))
        val todo = evening.copy(start = null, end = null)
        plans.edit(item(), todo)
        assertTrue(item().edited)
        assertNull(db.plans().byId(id)?.startMinute)
        assertNull(db.plans().byId(id)?.endMinute)
    }

    @Test
    fun `当天待办没有时间，存取都还是没有时间`() = runTest {
        write(PlanWrite.Put("p1", PlanDraft("交报告", null, monday)))

        assertNull(item().start)
        assertNull(item().end)
        assertFalse(item().isTimed)
    }

    @Test
    fun `本人改过的计划，写入它的应用再写、再删都不动`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val mine = evening.copy(title = "我自己改的时间", start = LocalTime.of(21, 0), end = LocalTime.of(22, 0))
        plans.edit(item(), mine)
        assertTrue(item().edited)

        val attempts = write(PlanWrite.Put("p1", evening), PlanWrite.Remove("p1"))

        assertEquals(listOf(PlanWriteOutcome.KEPT_BY_USER, PlanWriteOutcome.KEPT_BY_USER), attempts)
        assertEquals("我自己改的时间", item().title)
        assertEquals(LocalTime.of(21, 0), item().start)
    }

    @Test
    fun `本人勾了完成的计划，写入它的应用再写、再删都不动；取消勾选之后又能改了`() = runTest {
        write(PlanWrite.Put("p1", evening))
        plans.setDone(item(), true)
        assertFalse(item().edited)

        assertEquals(listOf(PlanWriteOutcome.KEPT_BY_USER), write(PlanWrite.Put("p1", evening.copy(title = "新标题"))))
        assertEquals(listOf(PlanWriteOutcome.KEPT_BY_USER), write(PlanWrite.Remove("p1")))
        assertEquals("复习高数", item().title)

        plans.setDone(item(), false)

        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Put("p1", evening.copy(title = "新标题"))))
        assertEquals("新标题", item().title)
    }

    @Test
    fun `本人在聊天里说做完了，写入它的应用能标上，标完之后也不能再改内容`() = runTest {
        write(PlanWrite.Put("p1", evening))

        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Mark("p1", true)))

        assertTrue(item().done)
        assertEquals(listOf(PlanWriteOutcome.KEPT_BY_USER), write(PlanWrite.Put("p1", evening.copy(title = "新标题"))))
    }

    @Test
    fun `本人改过内容的计划，本人说做完了照样能标上`() = runTest {
        write(PlanWrite.Put("p1", evening))
        plans.edit(item(), evening.copy(title = "我改的"))

        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Mark("p1", true)))

        assertTrue(item().done)
    }

    @Test
    fun `本人删掉的计划，调用方说要改它时报没有，不会写回来`() = runTest {
        write(PlanWrite.Put("p1", evening))
        plans.delete(item())

        assertEquals(listOf(PlanWriteOutcome.MISSING), write(PlanWrite.Put("p1", evening, updateOnly = true)))

        assertTrue(all().isEmpty())
    }

    @Test
    fun `调用方说要改的计划还在，就照常改`() = runTest {
        write(PlanWrite.Put("p1", evening))

        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Put("p1", evening.copy(title = "新标题"), updateOnly = true)))

        assertEquals("新标题", item().title)
    }

    @Test
    fun `打开面板什么都没改就保存，不算本人改过`() = runTest {
        write(PlanWrite.Put("p1", evening))

        plans.edit(item(), evening)

        assertFalse(item().edited)
        assertEquals(listOf(PlanWriteOutcome.APPLIED), write(PlanWrite.Put("p1", evening.copy(title = "新标题"))))
    }

    @Test
    fun `同样的内容和完成状态重复写入时保留最后修改时间`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val saved = checkNotNull(db.plans().byId(id)).copy(createdAt = 1_000, updatedAt = 2_000)
        db.plans().upsert(listOf(saved))
        val repeated = write(PlanWrite.Put("p1", evening, updateOnly = true), PlanWrite.Mark("p1", false))
        assertEquals(listOf(PlanWriteOutcome.APPLIED, PlanWriteOutcome.APPLIED), repeated)
        assertEquals(saved, db.plans().byId(id))
        plans.setDone(item(), false)
        assertEquals(saved, db.plans().byId(id))

        plans.applyFromApp(app, "新名称", listOf(PlanWrite.Put("p1", evening)))
        assertEquals("新名称", item().sourceName)
        assertTrue(item().updatedAt.toEpochMilli() > saved.updatedAt)
    }

    @Test
    fun `一批写进来的待办按写入的顺序列`() = runTest {
        val titles = (1..8).map { "待办$it" }

        // ID 故意和写入顺序相反：真实的 ID 是随机的，创建时间一样时靠 ID 排出来的顺序和写入无关
        write(*titles.mapIndexed { i, title -> PlanWrite.Put("t${9 - i}", PlanDraft(title, null, monday)) }.toTypedArray())

        assertEquals(titles, all().sortedWith(PLAN_ORDER).map { it.title })
    }

    @Test
    fun `没有的 ID 删不了、标不了，如实说没有`() = runTest {
        assertEquals(
            listOf(PlanWriteOutcome.MISSING, PlanWriteOutcome.MISSING),
            write(PlanWrite.Remove("nope"), PlanWrite.Mark("nope", true)),
        )
    }

    @Test
    fun `一个应用碰不到别的应用写入的计划，也碰不到本人加的`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val userPlan = plans.add(evening.copy(title = "本人加的"))

        val other = plans.applyFromApp("top.shijian.app", "拾笺", listOf(PlanWrite.Remove("p1"), PlanWrite.Remove(userPlan)))

        assertEquals(listOf(PlanWriteOutcome.MISSING, PlanWriteOutcome.MISSING), other)
        assertEquals(setOf(id, userPlan), all().map { it.id }.toSet())
    }

    @Test
    fun `编号前缀与计划来源不同时保留原计划并撤销整批写入`() = runTest {
        write(PlanWrite.Put("p1", evening))
        val legacy = checkNotNull(db.plans().byId(id)).copy(source = PlanItem.SOURCE_USER, sourceName = null)
        db.plans().upsert(listOf(legacy))
        for (operation in listOf(
            PlanWrite.Put("p1", evening.copy(title = "更新")),
            PlanWrite.Mark("p1", true),
            PlanWrite.Remove("p1"),
        )) {
            assertFailsWith<IllegalArgumentException> { write(PlanWrite.Put("p2", evening), operation) }
            assertEquals(listOf(legacy), db.plans().getAll())
        }
    }

    @Test
    fun `一批写到一半失败，整批不生效，课表上不会留下半周`() = runTest {
        write(PlanWrite.Put("p1", evening))
        // 让 SQLite 真的在第三项上失败：内容校验都过了，写库时才出事
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_on_bad BEFORE INSERT ON plan_item WHEN NEW.title = '写不进去' " +
                "BEGIN SELECT RAISE(ABORT, '写不进去'); END",
        )

        assertFailsWith<SQLiteConstraintException> {
            write(
                PlanWrite.Put("p2", evening),
                PlanWrite.Remove("p1"),
                PlanWrite.Put("p3", evening.copy(title = "写不进去")),
            )
        }

        assertEquals(listOf(id), all().map { it.id })
    }

    @Test
    fun `一批里同时写、删、标，一次做完，每项各报各的结果`() = runTest {
        write(PlanWrite.Put("old", evening), PlanWrite.Put("keep", evening))

        val outcomes = write(
            PlanWrite.Remove("old"),
            PlanWrite.Put("new", evening.copy(title = "新的")),
            PlanWrite.Mark("keep", true),
            PlanWrite.Remove("nope"),
        )

        assertEquals(
            listOf(PlanWriteOutcome.APPLIED, PlanWriteOutcome.APPLIED, PlanWriteOutcome.APPLIED, PlanWriteOutcome.MISSING),
            outcomes,
        )
        assertEquals(
            setOf(PlanRepository.externalId(app, "new"), PlanRepository.externalId(app, "keep")),
            all().map { it.id }.toSet(),
        )
    }

    @Test
    fun `逾期计划移到今天查询只出现一次`() = runTest {
        write(PlanWrite.Put("p1", evening.copy(date = monday.minusDays(1))))
        suspend fun read() = plans.window(monday, monday.plusDays(1), true).second
        assertEquals(listOf(id), read().map { it.id })
        write(PlanWrite.Put("p1", evening))
        val items = read()
        assertEquals(listOf(id), items.map { it.id })
    }

    @Test
    fun `按日期取包含开头不包含结尾且可同时读取未完成的逾期计划`() = runTest {
        write(
            PlanWrite.Put("before", evening.copy(date = monday.minusDays(1))),
            PlanWrite.Put("start", evening),
            PlanWrite.Put("last", evening.copy(date = monday.plusDays(6))),
            PlanWrite.Put("after", evening.copy(date = monday.plusDays(7))),
            PlanWrite.Put("doneBefore", evening.copy(date = monday.minusDays(2))),
            PlanWrite.Mark("doneBefore", true),
        )

        fun ids(items: List<PlanItem>) = items.map { it.id.removePrefix(PlanRepository.externalId(app, "")) }.toSet()
        assertEquals(setOf("start", "last"), ids(plans.between(monday, monday.plusDays(7))))
        assertEquals(setOf("before", "start", "last"), ids(plans.window(monday, monday.plusDays(7), true).second))
    }

    @Test
    fun `本人加的计划没有来源名，本人怎么改都不算别的应用的东西`() = runTest {
        plans.add(evening.copy(title = "本人加的"))
        plans.edit(all().single(), evening.copy(title = "又改了"))

        val item = all().single()
        assertEquals(PlanItem.SOURCE_USER, item.source)
        assertNull(item.sourceName)
        assertFalse(item.isFromApp)
        assertFalse(item.edited)
        assertEquals("又改了", item.title)

        plans.delete(item)
        assertTrue(all().isEmpty())
    }
}
