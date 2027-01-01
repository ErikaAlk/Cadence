package click.erikaalk.cadence.share

import android.content.ContentProvider
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import click.erikaalk.coloroskit.tokens.CoTokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import kotlin.math.roundToInt

private const val PREFIX = "click.erikaalk.cadence.permission."

internal enum class AccessScope(val permission: String, val title: String, val detail: String) {
    READ(PREFIX + "READ_SCHEDULE", "读取课表", "包括课程、时间、地点、教师、校历和个人计划"),
    WRITE(PREFIX + "WRITE_SCHEDULE", "写入活动与计划", "只能修改或删除该应用自己添加的内容"),
    CAMPUS(PREFIX + "READ_CAMPUS_TRANSACTIONS", "读取校园卡交易记录", "包括学校、交易时间、金额、商户和交易编号"),
}

/** [connected] 为 false 的应用走系统运行时权限，Cadence 只能在系统已允许的范围内放行或拦下。 */
internal data class AccessClient(
    val name: String,
    val packageName: String,
    val identity: String,
    val connected: Boolean,
    val scopes: Set<AccessScope>,
    val systemGranted: Set<AccessScope>,
    val granted: Set<AccessScope>,
) {
    fun needsSystemGrant(scope: AccessScope) = !connected && scope !in systemGranted
}

/** [complete] 为 false 表示系统没有给出完整的应用列表，可能有应用没列出来。 */
internal data class AccessClients(val items: List<AccessClient>, val complete: Boolean)

internal class AppAccess private constructor(private val context: Context) {
    private val packages = context.packageManager
    private val decisions = PreferenceDataStoreFactory.create {
        context.noBackupFilesDir.resolve("app_access.preferences_pb")
    }

    private fun client(pkg: String, prefs: Preferences, uid: Int? = null): AccessClient? {
        val flags = PackageManager.GET_PERMISSIONS or if (Build.VERSION.SDK_INT >= 28)
            PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = packages.getPackageInfo(pkg, flags)
        val app = info.applicationInfo ?: return null
        if (!app.enabled || uid != null && uid != app.uid) return null
        val requested = info.requestedPermissions.orEmpty()
        // 客户端先于 Cadence 安装时系统不会补发 CONNECT，所以只看清单里的声明
        val connected = CONNECT in requested
        val scopes = AccessScope.entries.filterTo(mutableSetOf()) {
            it.permission in requested && (connected || it != AccessScope.CAMPUS || pkg == MINTO)
        }
        if (scopes.isEmpty()) return null
        val signatures = PackageInfoCompat.getSignatures(packages, pkg)
        if (signatures.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val signer = signatures.map { signature ->
            android.util.Base64.encodeToString(digest.digest(signature.toByteArray()), android.util.Base64.NO_WRAP)
        }.sorted().joinToString(",")
        val identity = "$pkg:${app.uid}:${info.firstInstallTime}:$signer"
        val systemGranted = scopes.filterTo(mutableSetOf()) {
            packages.checkPermission(it.permission, pkg) == PackageManager.PERMISSION_GRANTED
        }
        val granted = scopes.filterTo(mutableSetOf()) { scope ->
            val decision = prefs[key(identity, scope)]
            if (connected) decision ?: (scope in systemGranted && (scope != AccessScope.CAMPUS || pkg == MINTO))
            else scope in systemGranted && decision != false
        }
        val label = app.loadLabel(packages).toString().lineSequence().first().take(80)
        return AccessClient(label, pkg, identity, connected, scopes, systemGranted, granted)
    }

    private fun key(identity: String, scope: AccessScope) = booleanPreferencesKey("$identity:${scope.permission}")

    /**
     * 清单里声明过任意一项 Cadence 数据权限的应用都算。
     * 系统不给应用列表时，声明了 CLIENT 入口的应用仍能通过清单里的 queries 找到。
     */
    suspend fun clients(): AccessClients {
        val prefs = decisions.data.first()
        val installed = packages.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        val declared = installed.filter { info ->
            info.requestedPermissions.orEmpty().any { name -> AccessScope.entries.any { it.permission == name } }
        }.map { it.packageName }
        val entries = packages.queryIntentActivities(Intent("click.erikaalk.cadence.action.CLIENT"), 0)
            .map { it.activityInfo.packageName }
        return AccessClients(
            items = (declared + entries).distinct().mapNotNull { client(it, prefs) }
                .sortedWith(compareBy({ it.name }, { it.packageName })),
            // 完整列表里必有系统框架包 android
            complete = canListApps() || installed.any { it.packageName == "android" },
        )
    }

    /** 系统桌面上的应用图标，按页头的最大尺寸取一份，列表里缩小用。 */
    fun icon(pkg: String): ImageBitmap {
        val size = (CoTokens.AppInfo.iconSize.value * context.resources.displayMetrics.density).roundToInt()
        return packages.getApplicationIcon(pkg).toBitmap(size, size).asImageBitmap()
    }

    fun canListApps(): Boolean =
        context.checkSelfPermission(LIST_APPS) == PackageManager.PERMISSION_GRANTED

    suspend fun find(pkg: String): AccessClient? = client(pkg, decisions.data.first())

    /** [scopes] 一起改，要么全部保存，要么都不动。 */
    suspend fun set(client: AccessClient, scopes: Set<AccessScope>, allow: Boolean): Boolean {
        var saved = false
        decisions.edit { prefs ->
            val current = client(client.packageName, prefs) ?: return@edit
            if (current.identity != client.identity || !current.scopes.containsAll(scopes)) return@edit
            scopes.forEach { scope ->
                val key = key(client.identity, scope)
                // 走系统权限的应用只记“拦下”，放行以系统权限为准
                if (allow && !current.connected) prefs.remove(key) else prefs[key] = allow
            }
            saved = true
        }
        return saved
    }

    fun allows(pkg: String, uid: Int, scope: AccessScope): Boolean {
        if (uid == Process.myUid()) return true
        val prefs = runBlocking { decisions.data.first() }
        return client(pkg, prefs, uid)?.granted?.contains(scope) == true
    }

    companion object {
        const val CONNECT = PREFIX + "CONNECT"
        /** 国内系统的“读取应用列表”权限，需要运行时申请。原生 Android 没有这项权限。 */
        const val LIST_APPS = "com.android.permission.GET_INSTALLED_APPS"
        private const val MINTO = "click.erikaalk.minto"
        @Volatile private var instance: AppAccess? = null
        fun get(context: Context): AppAccess = instance ?: synchronized(this) {
            instance ?: AppAccess(context.applicationContext).also { instance = it }
        }
    }
}

internal fun ContentProvider.allowed(scope: AccessScope): Boolean {
    val pkg = callingPackage ?: return false
    return AppAccess.get(requireNotNull(context)).allows(pkg, Binder.getCallingUid(), scope)
}

internal fun ContentProvider.accessStatus(method: String, arg: String?, vararg scopes: AccessScope): Bundle? {
    if (method != "checkAccess") return null
    val scope = scopes.firstOrNull { it.permission == arg }
    return Bundle().apply { putBoolean("granted", scope != null && allowed(scope)) }
}
