package dev.bipinnatus.messaging.core.data.di

/**
 * 拉黑/解拉黑结果 toast 的写缝(S12 会话仓库翻转的 :app UI 写腿;S14/T14.5 自
 * ConversationUiAccess 按"读/写职能各归其位"拆出——与聚焦写面各自成缝)。语义锚 =
 * 旧 UpdateDestinationBlockedAction 的主线程 post toast(BugleActionToasts 同文案
 * ——字符串资源在 :app,经本缝触达)。
 *
 * 实现由 :app 绑定(LegacyConversationUiBridgeImpl,DataModule 经构造注入喂
 * RoomConversationRepository);消费方只有注入面(无 legacy 静态调用点),故不设
 * object/testOverride 三段式——testOverride 是为无图静态调用方(Robolectric 特征测试)
 * 设的,本缝的测试以构造 fake 直供(RoomConversationRepositoryLifecycleTest 同款)。
 */
interface DestinationBlockedToasts {
    /** 拉黑(true)/解拉黑(false)结果 toast(旧 BugleActionToasts.updateDestinationBlocked 同文案)。 */
    fun showDestinationBlockedToast(blocked: Boolean)
}
