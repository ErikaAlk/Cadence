package click.erikaalk.cadence.provider

/**
 * 调试用：留一份最近一次抓到的页面副本，给「解析诊断」导出。
 *
 * **默认关闭，只有 debug 构建会打开**（`CadenceApp` 里按 `BuildConfig.DEBUG` 设）。
 * 页面里有学号姓名，所以副本只写 App 私有目录，不进日志、不上传、不入库。
 */
object ProviderDebug {

    @Volatile
    var enabled: Boolean = false

    @Volatile
    var lastPageUrl: String? = null
        private set

    @Volatile
    var lastPageHtml: String? = null
        private set

    fun record(url: String, html: String) {
        if (!enabled) return
        lastPageUrl = url
        lastPageHtml = html
    }
}
