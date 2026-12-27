package click.erikaalk.cadence.ui.settings

import android.content.ContentResolver
import android.net.Uri
import click.erikaalk.cadence.data.ScheduleBackup
import click.erikaalk.cadence.data.SyncCoordinator
import click.erikaalk.cadence.model.Schedule
import java.io.File
import java.io.InputStreamReader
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

internal suspend fun ContentResolver.exportDocument(
    uri: Uri,
    sync: SyncCoordinator,
    openedAt: Long,
    content: suspend (Schedule) -> String,
): String? = withContext(Dispatchers.IO) {
    val cancelled = "课表已从备份恢复，请重新导出"
    val schedule = sync.scheduleForSharing(openedAt) ?: return@withContext cancelled
    val text = content(schedule)
    if (sync.restoreRevision != openedAt) return@withContext cancelled
    checkNotNull(openOutputStream(uri, "wt")) { "无法写入文件" }
        .bufferedWriter().use { it.write(text) }
    null
}
