/*
 * Phase 6 收敛:SendFailureNotifier 的 legacy 绑定。
 * legacy 锚点:ProcessSentMessageAction.java:319 与 MMS 终态同款
 * (BugleNotifications.update(false /*silent*/, UPDATE_ERRORS))。
 */
package com.android.messaging.datamodel

import com.android.messaging.datamodel.BugleNotifications
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.queue.SendFailureNotifier
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LegacySendFailureNotifier @Inject constructor() : SendFailureNotifier {
    override fun onSendFailed(messageId: Long, conversationId: String?, subId: Int) {
        BugleNotifications.update(false /*silent*/, BugleNotifications.UPDATE_ERRORS)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LegacyFailureNotifierModule {
    @Binds
    @Singleton
    abstract fun bindSendFailureNotifier(impl: LegacySendFailureNotifier): SendFailureNotifier
}
