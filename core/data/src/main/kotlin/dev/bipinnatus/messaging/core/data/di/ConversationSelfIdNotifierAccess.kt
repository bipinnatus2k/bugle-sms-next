package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.android.EntryPointAccessors

/**
 * 接收链(:core:data)播发会话 self id 变更的最小静态缝(S6/C4 静态缝的通告面,
 * S14/T14.5 自 ConversationUiAccess 按"读/写职能各归其位"拆出——播发不是读,自成
 * 一缝;模式照 [SyncAccess])。语义锚 = 旧接收链的本地广播:
 *
 *  - `UIIntents.broadcastConversationSelfIdChange`(UIIntentsImpl.java:321-327):会话
 *    self id 变更的本地广播——旧 updateConversationMetadataInTransaction **无条件**播发
 *    (BugleDatabaseOperations.java:549-555,未切换也通告当前 self id 的 quirk,
 *    BugleDatabaseOperations.java:541-543 vs 549-555),接收面特征测试 #2/#3 锁定。
 *
 * 播发本体**原样保留在 legacy**([UIIntents] 是 UI 面,:core:data 编译不可见),实现由
 * :app 绑定(LegacyConversationUiBridgeImpl);生产经 [MessagingCoreEntryPoint] 取图内
 * 单例,Robolectric 特征测试不用 Hilt、由测试支撑装 [testOverride](每测试须在 finally
 * 清除)。图不可用且无 override 时快速失败。
 */
object ConversationSelfIdNotifierAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。 */
    @Volatile
    var testOverride: ConversationSelfIdNotifier? = null

    /** 接收链消费的 self id 变更通告面(实现 = :app 的 legacy UIIntents 委托)。 */
    interface ConversationSelfIdNotifier {
        /** 旧 UIIntents.broadcastConversationSelfIdChange(UIIntentsImpl.java:321-327)。 */
        fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?)
    }

    /** 调用点用:`ConversationSelfIdNotifierAccess.notifier(context).broadcast…(…)`。 */
    @JvmStatic
    fun notifier(context: Context): ConversationSelfIdNotifier {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).conversationSelfIdNotifier()
    }
}
