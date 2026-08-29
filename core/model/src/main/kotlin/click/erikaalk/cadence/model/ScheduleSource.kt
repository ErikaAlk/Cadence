package click.erikaalk.cadence.model

import java.time.Instant

enum class SourceType { SCHOOL, MANUAL, IMPORT }

enum class AuthState {
    /** 从没登录过 */
    NOT_CONNECTED,

    /** 有可用的会话 */
    CONNECTED,

    /** 会话失效，需要用户重新登录；自动同步应当暂停 */
    AUTH_EXPIRED,

    /** 这个来源不需要认证（手动课程） */
    NOT_REQUIRED,
}

/**
 * 课表来源。数据库里不许出现 currentSchool = 兰州大学 这种字段。
 */
data class ScheduleSource(
    val id: String,
    val providerId: String,
    val displayName: String,
    val sourceType: SourceType,
    val enabled: Boolean = true,
    val syncEnabled: Boolean = true,
    val lastSyncTime: Instant? = null,
    val authState: AuthState = AuthState.NOT_CONNECTED,
)
