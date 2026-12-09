package dev.bipinnatus.messaging.feature.conversation.port.util

import android.os.UserManager

/**
 * 移植兼容:上游 `OsUtil.isSecondaryUser()`。
 *
 * 语义按本仓迁移后的实现对齐(`:core:data` `ReceiveSmsUseCase`/`DataModule`):
 * 副用户 = `UserManager.isSystemUser` 取反(API 24+,minSdk 26 可用)。
 * 上游实现按 serial != 0 判定,两者在正常设备上同义;取不到 UserManager 时按主用户处理。
 */
internal object OsUtil {
    fun isSecondaryUser(): Boolean {
        val context = PortAppContext.require()
        return context.getSystemService(UserManager::class.java)?.isSystemUser != true
    }
}
