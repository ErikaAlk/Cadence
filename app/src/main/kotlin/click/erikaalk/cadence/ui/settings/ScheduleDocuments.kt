package click.erikaalk.cadence.ui.settings

import android.content.ContentResolver
import android.net.Uri
import java.io.Reader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal suspend fun ContentResolver.exportDocument(uri: Uri, content: suspend () -> String) =
    withContext(Dispatchers.IO) {
        val text = content()
        checkNotNull(openOutputStream(uri, "wt")) { "无法写入文件" }
            .bufferedWriter().use { it.write(text) }
    }

internal suspend fun ContentResolver.readDocument(uri: Uri, read: (Reader) -> String): String =
    runInterruptible(Dispatchers.IO) {
        checkNotNull(openInputStream(uri)) { "无法读取文件" }
            .bufferedReader().use(read)
    }
