package dev.bipinnatus.messaging.core.data.di

/**
 * 会话页聚焦抑制的写缝(S12 会话仓库翻转的 :app UI 写腿;S14/T14.5 自
 * ConversationUiAccess 按"读/写职能各归其位"拆出——写面自成缝,与接收链读面/
 * 拉黑 toast 面互不相混)。语义锚 = 旧 DataModel.setFocusedConversation
 * (DataModel.java:56-58):内存抑制态,聚焦会话的新消息通知被过滤。
 *
 * 实现由 :app 绑定(LegacyConversationUiBridgeImpl,DataModule 经构造注入喂
 * RoomConversationRepository);消费方只有注入面(无 legacy 静态调用点),故不设
 * object/testOverride 三段式——testOverride 是为无图静态调用方(Robolectric 特征测试)
 * 设的,本缝的测试以构造 fake 直供(RoomConversationRepositoryLifecycleTest 同款)。
 */
interface ConversationFocusWrites {
    /**
     * 会话页聚焦写入(旧 DataModel.setFocusedConversation,DataModel.java:56-58——
     * 内存抑制态,聚焦会话的新消息通知被过滤;null = 离开页面清抑制)。
     */
    fun setFocusedConversation(conversationId: String?)
}
