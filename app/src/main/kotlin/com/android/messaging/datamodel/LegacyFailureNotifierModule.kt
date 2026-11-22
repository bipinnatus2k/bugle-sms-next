/*
 * Phase 6 收敛:SendFailureNotifier 的 legacy 绑定。
 * legacy 锚点:ProcessSentMessageAction.java:319 与 MMS 终态同款
 * (BugleNotifications.update(false /*silent*/, UPDATE_ERRORS))。
 */
package com.android.messaging.datamodel

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.queue.SendFailureNotifier
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

@Singleton
class LegacySendFailureNotifier @Inject constructor(
    // S13③:BugleNotifications 转发壳终结——UPDATE_ERRORS 单腿直呼现代通知器
    // (fire-and-forget 同旧 LegacyNotifierBridge GlobalScope(IO) 形态)。
    private val notifier: MessagingNotifier,
) : SendFailureNotifier {
    override fun onSendFailed(messageId: Long, conversationId: String?, subId: Int) {
        GlobalScope.launch(Dispatchers.IO) {
            notifier.updateErrors(false /* silent */)
        }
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
