package click.erikaalk.cadence.ui

import click.erikaalk.cadence.provider.ProviderError

internal fun ProviderError.Server.schoolServiceMessage(): String {
    val reason = when (code) {
        408, 504 -> "学校服务响应超时"
        429 -> "请求过于频繁"
        502, 503 -> "学校服务暂时不可用"
        else -> "学校服务异常"
    }
    return "$reason（$code），请稍后重试"
}
