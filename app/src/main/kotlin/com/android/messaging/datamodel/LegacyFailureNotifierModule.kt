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

/**
 * S11/T11.3:默认短信应用门的 :app 绑定(PhoneUtils 是 :app legacy 面,域接口在
 * :core:domain)。无状态现查(每次调用读系统默认应用身份,无缓存——身份可在设置页
 * 中途变更)。
 */
@Singleton
class PhoneUtilsDefaultSmsAppGate @Inject constructor() :
    dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate {
    override fun isDefaultSmsApp(): Boolean = try {
        com.android.messaging.util.PhoneUtils.getDefault().isDefaultSmsApp()
    } catch (_: Exception) {
        false
    }
}

@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
abstract class DefaultSmsAppGateModule {
    @dagger.Binds
    @javax.inject.Singleton
    abstract fun bindDefaultSmsAppGate(
        impl: PhoneUtilsDefaultSmsAppGate,
    ): dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
}
