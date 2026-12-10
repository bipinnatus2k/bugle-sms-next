package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action

import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * 会话动作前置条件(上游 `CheckConversationActionRequirements` 的活版本)。
 *
 * `PhoneUtils`(1,039 行 legacy)不搬:
 *  - `isSmsCapable` = 系统有电话特性;
 *  - `hasPreferredSmsSim` = true(本仓无"首选短信 SIM"偏好;发送门由默认短信角色 +
 *    底栏 SIM 选择承担);
 *  - 默认短信角色:API 29+ 走 `RoleManager`,API 26-28 回退
 *    `Telephony.Sms.getDefaultSmsPackage`(与上游 minSdk 36 的差异在此显式兜底)。
 */
internal fun interface CheckConversationActionRequirements {
    operator fun invoke(requiresPreferredSmsSim: Boolean): ConversationActionRequirementsResult
}

internal class CheckConversationActionRequirementsImpl @Inject constructor(
    @param:ApplicationContext
    private val context: Context,
) : CheckConversationActionRequirements {

    override operator fun invoke(
        requiresPreferredSmsSim: Boolean,
    ): ConversationActionRequirementsResult {
        return when {
            !isSmsCapable() -> ConversationActionRequirementsResult.SmsNotCapable

            requiresPreferredSmsSim && !hasPreferredSmsSim() -> {
                ConversationActionRequirementsResult.NoPreferredSmsSim
            }

            !hasDefaultSmsRole() -> ConversationActionRequirementsResult.MissingDefaultSmsRole

            else -> ConversationActionRequirementsResult.Ready
        }
    }

    private fun isSmsCapable(): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    }

    private fun hasPreferredSmsSim(): Boolean = true

    private fun hasDefaultSmsRole(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
            return roleManager.isRoleAvailable(RoleManager.ROLE_SMS) &&
                roleManager.isRoleHeld(RoleManager.ROLE_SMS)
        }

        @Suppress("DEPRECATION")
        return Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
    }
}
