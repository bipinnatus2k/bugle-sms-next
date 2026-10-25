package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.android.EntryPointAccessors

/**
 * 接收链(:core:data)读取 UI 会话焦点/可观察态的最小静态缝(S6/C4 静态缝的读面,
 * S14/T14.5 自 ConversationUiAccess 按"读/写职能各归其位"拆出;模式照 [SyncAccess])。
 * 语义锚 = 旧接收链里的两个 DataModel 读点:
 *
 *  - `DataModel.isFocusedConversation` / `isNewMessageObservable`(DataModel.java:125-129 /
 *    :144-147):接收可见性判定输入(read = values READ || focused;seen = read ||
 *    observable || blocked,ReceiveSmsMessageAction.java:107-110;MMS 侧
 *    mRead = focused、mSeen = observable,ProcessDownloadedMmsAction.java:469-476)。
 *
 * 读点本体**原样保留在 legacy**([DataModel] 是 UI 生命周期态,:core:data 编译不可见),
 * 实现由 :app 绑定(LegacyConversationUiBridgeImpl);生产经 [MessagingCoreEntryPoint]
 * 取图内单例,Robolectric 特征测试不用 Hilt、由测试支撑装 [testOverride](每测试须在
 * finally 清除)。图不可用且无 override 时快速失败。
 */
object ConversationUiReadAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。 */
    @Volatile
    var testOverride: ConversationUiReads? = null

    /** 接收链消费的 UI 读面(实现 = :app 的 legacy DataModel 委托)。 */
    interface ConversationUiReads {
        /** 旧 DataModel.isFocusedConversation(DataModel.java:125-129)。 */
        fun isFocusedConversation(conversationId: String): Boolean

        /** 旧 DataModel.isNewMessageObservable(DataModel.java:144-147)。 */
        fun isNewMessageObservable(conversationId: String): Boolean
    }

    /** 接收链调用点用:`ConversationUiReadAccess.reads(context).isFocusedConversation(id)`。 */
    @JvmStatic
    fun reads(context: Context): ConversationUiReads {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).conversationUiReads()
    }
}
