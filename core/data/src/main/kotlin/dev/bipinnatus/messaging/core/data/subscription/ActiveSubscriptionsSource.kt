package dev.bipinnatus.messaging.core.data.subscription

import android.annotation.SuppressLint
import android.content.Context
import android.telephony.SubscriptionManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 活动订阅 id 源(B1:SIM 选择器数据源的活动性过滤)。
 *
 * 语义锚点:旧 `ParticipantData.isActiveSubscription`——self 行的 sub_id 必须 ∈ 系统
 * 当前活动订阅列表才算可用(旧选择器经 `SelfParticipantsData.getSelfParticipants(true)`
 * 过滤,ConversationData.java:396)。拆成小缝是为了仓库测试可注入假源(:core:data
 * 不引 legacy)。
 */
interface ActiveSubscriptionsSource {
    /** 当前活动订阅 id 集合(无权限/无卡返回空集 → 选择器隐藏,与旧空列表行为一致)。 */
    fun activeSubIds(): Set<Int>
}

/** [ActiveSubscriptionsSource] 的 telephony 实现(READ_PHONE_STATE 缺失时安全回退空集)。 */
@Singleton
class TelephonyActiveSubscriptionsSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActiveSubscriptionsSource {
    @SuppressLint("MissingPermission")
    override fun activeSubIds(): Set<Int> = try {
        SubscriptionManager.from(context).activeSubscriptionInfoList
            ?.map { it.subscriptionId }
            ?.toSet()
            ?: emptySet()
    } catch (_: SecurityException) {
        emptySet()
    }
}
