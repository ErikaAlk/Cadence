package click.erikaalk.cadence.ui.login

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import click.erikaalk.cadence.graph
import click.erikaalk.cadence.model.AuthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 教务登录。**用户在学校自己的页面上登录，Cadence 不碰账号密码**，
 * 登录完成后只取走后续同步真正需要的 cookie。
 */
class LoginActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID).orEmpty()
        val provider = graph.registry[providerId]
        if (provider == null) {
            finish()
            return
        }

        if (intent.getBooleanExtra(EXTRA_FRESH, false)) clearCookies()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 统一身份认证页有动态防护，需要正常的浏览器行为，别改 UA
            webViewClient = object : WebViewClient() {
                /**
                 * 有的教务把 CAS 的 service 参数写死成 http，认证通过后就往明文地址回跳。
                 * Android 9+ 默认禁明文，那一跳直接死在 ERR_CLEARTEXT_NOT_PERMITTED 上——
                 * 页面停在错误页，ticket 没人消费，登录等于没做。
                 * 这里把主框架的 http 导航升级成 https 再走（站点本来也是 301 到 https）。
                 */
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val https = httpsUpgrade(request) ?: return false
                    view.loadUrl(https)
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (finished) return
                    if (!provider.auth.isLoginComplete(url)) return
                    val cookies = readCookies(provider.metadata.cookieDomains)
                    val session = provider.auth.extractSession(cookies) ?: return
                    finished = true
                    CoroutineScope(Dispatchers.Default).launch {
                        graph.authStore.save(providerId, session)
                        graph.repository.setAuthState(providerId, AuthState.CONNECTED)
                        runOnUiThread {
                            setResult(Activity.RESULT_OK)
                            finish()
                        }
                    }
                }
            }
        }
        setContentView(webView)
        webView.loadUrl(provider.metadata.loginUrl)
    }

    /** 只升级默认端口的主框架导航：自定义端口的 http 服务多半没有同端口的 https。 */
    private fun httpsUpgrade(request: WebResourceRequest): String? {
        if (!request.isForMainFrame) return null
        val url = request.url
        if (!"http".equals(url.scheme, ignoreCase = true)) return null
        if (url.port != -1 && url.port != 80) return null
        val host = url.host ?: return null
        return url.buildUpon().scheme("https").encodedAuthority(host).build().toString()
    }

    private fun readCookies(domains: List<String>): Map<String, String> {
        val manager = CookieManager.getInstance()
        val out = mutableMapOf<String, String>()
        for (domain in domains) {
            val raw = manager.getCookie("https://$domain") ?: continue
            raw.split(';').forEach { part ->
                val pair = part.trim().split('=', limit = 2)
                if (pair.size == 2 && pair[0].isNotBlank()) out[pair[0]] = pair[1]
            }
        }
        return out
    }

    private fun clearCookies() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PROVIDER_ID = "provider_id"
        private const val EXTRA_FRESH = "fresh"

        fun intent(context: Context, providerId: String, fresh: Boolean = false): Intent =
            Intent(context, LoginActivity::class.java)
                .putExtra(EXTRA_PROVIDER_ID, providerId)
                .putExtra(EXTRA_FRESH, fresh)
    }
}
