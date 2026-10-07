package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.android.EntryPointAccessors

/**
 * 接收链(:core:data)读取 UI 会话焦点态与播发 self id 变更的最小静态缝(S6/C4;模式照
 * [SyncAccess])。语义权威 = 旧接收链里的两个 DataModel/UI 读点:
 *
 *  - `DataModel.isFocusedConversation` / `isNewMessageObservable`(DataModel.java:125-129 /
 *    :144-147):接收可见性判定输入(read = values READ || focused;seen = read ||
 *    observable || blocked,ReceiveSmsMessageAction.java:107-110;MMS 侧
 *    mRead = focused、mSeen = observable,ProcessDownloadedMmsAction.java:469-476);
 *  - `UIIntents.broadcastConversationSelfIdChange`(UIIntentsImpl.java:321-327):会话
 *    self id 变更的本地广播——旧 updateConversationMetadataInTransaction **无条件**播发
 *    (BugleDatabaseOperations.java:549-555,未切换也通告当前 self id 的 quirk,
 *    BugleDatabaseOperations.java:541-543 vs 549-555),接收面特征测试 #2/#3 锁定。
 *
 * 读点本体**原样保留在 legacy**([DataModel]/[UIIntents] 是 UI 生命周期态,:core:data
 * 编译不可见),实现由 :app 绑定([LegacyConversationUiReads]);生产经
 * [MessagingCoreEntryPoint] 取图内单例,Robolectric 特征测试不用 Hilt、由测试支撑装
 * [testOverride](每测试须在 finally 清除)。图不可用且无 override 时快速失败。
 */
object ConversationUiAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。 */
    @Volatile
    var testOverride: UiReads? = null

    /** 接收链消费的 UI 读/播发面(实现 = :app 的 legacy DataModel/UIIntents 委托)。 */
    interface UiReads {
        /** 旧 DataModel.isFocusedConversation(DataModel.java:125-129)。 */
        fun isFocusedConversation(conversationId: String): Boolean

        /** 旧 DataModel.isNewMessageObservable(DataModel.java:144-147)。 */
        fun isNewMessageObservable(conversationId: String): Boolean

        /** 旧 UIIntents.broadcastConversationSelfIdChange(UIIntentsImpl.java:321-327)。 */
        fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?)

        /**
         * 会话页聚焦写入(S12 会话仓库翻转;旧 DataModel.setFocusedConversation,
         * DataModel.java:56-58——内存抑制态,聚焦会话的新消息通知被过滤)。
         */
        fun setFocusedConversation(conversationId: String?)

        /**
         * 拉黑/解拉黑结果 toast(S12 会话仓库翻转;旧 UpdateDestinationBlockedAction 的
         * 主线程 post toast,BugleActionToasts 同文案——字符串资源在 :app,经本缝触达)。
         */
        fun showDestinationBlockedToast(blocked: Boolean)
    }

    /** 接收链调用点用:`ConversationUiAccess.reads(context).isFocusedConversation(id)`。 */
    @JvmStatic
    fun reads(context: Context): UiReads {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).conversationUiReads()
    }
}
