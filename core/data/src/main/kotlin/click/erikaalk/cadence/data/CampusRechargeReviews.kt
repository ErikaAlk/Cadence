package click.erikaalk.cadence.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CampusRechargeReviews(private val context: Context) {
    enum class Review { CONFIRMED, UNCONFIRMED, UNAVAILABLE }

    suspend fun reviewed(sourceId: String, accountKey: String, recordId: String): Review = withContext(Dispatchers.IO) {
        val authority = "click.erikaalk.minto.campus.reviews"
        // 旧版 Minto 无此接口时继续保留人工核对入口。
        if (context.packageManager.resolveContentProvider(authority, 0)?.packageName != "click.erikaalk.minto") return@withContext Review.UNAVAILABLE
        val uri = Uri.parse("content://$authority/reviewed").buildUpon()
            .appendQueryParameter("source", sourceId).appendQueryParameter("account", accountKey)
            .appendQueryParameter("record", recordId).build()
        val cursor = context.contentResolver.query(uri, null, null, null, null) ?: return@withContext Review.UNAVAILABLE
        cursor.use {
            check(it.moveToFirst())
            if (it.getInt(it.getColumnIndexOrThrow("reviewed")) == 1) Review.CONFIRMED else Review.UNCONFIRMED
        }
    }
}
