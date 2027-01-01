package click.erikaalk.cadence.share

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.provider.*
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.temporal.ChronoUnit

open class CampusTransactionsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        if (!allowed(AccessScope.CAMPUS)) throw SecurityException("请在 Cadence 中授权读取校园卡交易记录")
        val graph = requireNotNull(context).graph
        return runBlocking {
            graph.awaitSources()
            when (uri.pathSegments.singleOrNull()) {
                "sources" -> MatrixCursor(arrayOf("source_id", "name")).apply {
                    graph.repository.currentSources().forEach { source ->
                        val provider = graph.registry[source.id]
                        if (provider?.campusCard != null) addRow(arrayOf(source.id, provider.metadata.displayName))
                    }
                }
                "transactions" -> {
                    val source = requireNotNull(uri.getQueryParameter("source"))
                    require(graph.registry[source]?.campusCard != null) { "来源不支持校园卡" }
                    val from = LocalDate.parse(requireNotNull(uri.getQueryParameter("from")))
                    val to = LocalDate.parse(requireNotNull(uri.getQueryParameter("to")))
                    val offset = requireNotNull(uri.getQueryParameter("offset")?.toIntOrNull())
                    require(ChronoUnit.DAYS.between(from, to) in 0..30 && offset >= 0)
                    val cursor = MatrixCursor(arrayOf("id", "occurred_at", "amount_minor", "kind", "title", "merchant", "merchant_kind"))
                    when (val result = graph.accounts.transactions(source, from, to, offset, 100)) {
                        is ProviderResult.Success -> {
                            val page = result.value
                            page.records.forEach { r -> cursor.addRow(arrayOf<Any>(r.id, r.occurredAt, r.amountMinor, r.kind, r.title, r.merchant, r.merchantKind)) }
                            cursor.extras = Bundle().apply {
                                putString("status", "ok")
                                putString("account_key", page.accountKey)
                                putInt("total", page.total)
                                putInt("next_offset", page.nextOffset ?: -1)
                            }
                        }
                        is ProviderResult.Failure -> cursor.extras = Bundle().apply {
                            putString("status", "error")
                            putString("error", when (val e = result.error) {
                                ProviderError.AuthExpired -> "请在 Cadence 重新登录学校账号"
                                is ProviderError.ParseFailed -> e.detail
                                else -> "学校交易记录读取失败，请稍后重试"
                            })
                        }
                    }
                    cursor
                }
                else -> throw IllegalArgumentException("未知校园卡接口")
            }
        }
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.click.erikaalk.cadence.campus"
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException("只读接口")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException("只读接口")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException("只读接口")
}

class ConnectedCampusProvider : CampusTransactionsProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        accessStatus(method, arg, AccessScope.CAMPUS)
}
