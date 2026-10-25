package com.android.messaging.datamodel.action

import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.RoomConversationRepository
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.di.ConversationFocusWrites
import dev.bipinnatus.messaging.core.data.di.DestinationBlockedToasts
import dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import kotlinx.coroutines.runBlocking

/**
 * S12 harness bridge:Java 特征测试(SmokeCharacterizationTest)无法直接装配 Kotlin 链,
 * 故以 Kotlin 桥承载"S12 直写链最小装配 + runBlocking 收口"(实现内部 withContext(IO)
 * 复现旧 action 的工作线程执行)。真 Room 库 + 真 telephony 网关(TelephonySmsGatewayImpl
 * 走 ShadowContentResolver);通知/UI 面为本裁判 no-op——markRead 的通知/渠道腿由
 * core/data 的 RoomConversationRepositoryLifecycleTest 以记录型 fake 裁判,本裁判只锚
 * telephony 双写与本地置位。
 */
fun buildMarkReadChainForCharacterization(
    roomDatabase: BugleDatabase,
    appContext: Context,
): ConversationRepository {
    val gateway = TelephonySmsGatewayImpl(appContext)
    return RoomConversationRepository(
        roomDatabase,
        object : ActiveSubscriptionsSource {
            override fun activeSubIds(): Set<Int> = emptySet()
        },
        SyncConversationOrchestrator(
            database = roomDatabase,
            gateway = gateway,
            simCountryForSub = { null },
        ),
        gateway,
        NoopMessagingNotifier,
        NoopUiWrites,
        NoopUiWrites,
    )
}

fun runBlockingMarkConversationRead(
    repository: ConversationRepository,
    conversationId: String,
) {
    runBlocking { repository.markConversationRead(conversationId) }
}

/** 本裁判 no-op 通知面。 */
private object NoopMessagingNotifier : MessagingNotifier {
    override suspend fun updateMessages(silent: Boolean, conversationId: String?) = Unit

    override suspend fun updateErrors(silent: Boolean) = Unit

    override suspend fun refreshAfterMarkRead(conversationId: String) = Unit

    override suspend fun refreshAfterMarkAllSeen() = Unit

    override suspend fun deleteConversationChannel(conversationId: String) = Unit
}

/** 本裁判 no-op UI 写缝(聚焦写入/toast 不留痕;S14/T14.5 拆缝后一并为两写缝供 no-op)。 */
private object NoopUiWrites : ConversationFocusWrites, DestinationBlockedToasts {
    override fun setFocusedConversation(conversationId: String?) = Unit

    override fun showDestinationBlockedToast(blocked: Boolean) = Unit
}
