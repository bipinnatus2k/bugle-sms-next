package dev.bipinnatus.messaging.feature.conversation.port.util

/**
 * 移植兼容:上游 `OsUtil.isSecondaryUser()`。本仓不区分多用户场景,恒为 false;
 * 若后续需要真实判定,在适配层换成 `UserManager` 查询。
 */
internal object OsUtil {
    fun isSecondaryUser(): Boolean = false
}
