package click.erikaalk.cadence.ui.settings

import android.content.ContentResolver
import android.net.Uri
import click.erikaalk.cadence.data.ScheduleBackup
import click.erikaalk.cadence.data.SyncCoordinator
import click.erikaalk.cadence.model.Schedule
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.Reader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** 文件提供方可能是网盘。先完成数据库快照，避免在事务里等待网络。 */
internal suspend fun ContentResolver.exportBackup(uri: Uri, cacheDir: File, backup: ScheduleBackup) =
    withContext(Dispatchers.IO) {
        val file = File.createTempFile("schedule-", ".json", cacheDir)
        try {
            file.outputStream().use { output ->
                file.inputStream().use { input ->
                    // Android 允许移除已打开的文件。进程退出时系统也会释放快照。
                    check(file.delete())
                    output.bufferedWriter().use { backup.exportTo(it) }
                    runInterruptible {
                        checkNotNull(openOutputStream(uri, "wt")) { "无法写入文件" }.use { input.copyTo(it) }
                    }
                }
            }
        } finally {
            if (file.exists()) check(file.delete())
        }
    }

internal suspend fun <T> ContentResolver.readDocument(uri: Uri, read: (Reader) -> T): T =
    runInterruptible(Dispatchers.IO) {
        checkNotNull(openInputStream(uri)) { "无法读取文件" }
            .let { InputStreamReader(it, Charsets.UTF_8.newDecoder()) }.buffered().use(read)
    }

private const val EXPORT_CANCELLED = "课表已从备份恢复，请重新导出"

internal suspend fun ContentResolver.exportDocument(
    uri: Uri,
    sync: SyncCoordinator,
    openedAt: Long,
    content: suspend (Schedule) -> String,
): String? = withContext(Dispatchers.IO) {
    val schedule = sync.scheduleForSharing(openedAt) ?: return@withContext EXPORT_CANCELLED
    val text = content(schedule)
    if (sync.restoreRevision != openedAt) return@withContext EXPORT_CANCELLED
    checkNotNull(openOutputStream(uri, "wt")) { "无法写入文件" }.writeSchedule(sync, openedAt, text)
}

internal fun OutputStream.writeSchedule(sync: SyncCoordinator, openedAt: Long, text: String): String? =
    bufferedWriter().use {
        // 打开网盘文件可能需要等待，此时备份恢复也可能已完成。
        if (sync.restoreRevision != openedAt) return@use EXPORT_CANCELLED
        it.write(text)
        null
    }
