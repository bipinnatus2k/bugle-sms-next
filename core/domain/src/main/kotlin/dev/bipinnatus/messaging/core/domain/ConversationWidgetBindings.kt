package dev.bipinnatus.messaging.core.domain

/**
 * 会话小部件绑定真相源(域契约):单会话小部件与 widgetId 的绑定读/写点。
 *
 * S7a/P6 起绑定落 DataStore(键 "widget_conversation_id_<appWidgetId>",
 * PrefsMigrator 自 legacy "bugle_widgets" 一次性迁入);hygiene T2.3(2026-10-06)
 * 把读点收进本接口 —— widget 模块只见 domain 契约,DataStore 实现留在 :core:data。
 * S14/T14.4(2026-10-25)把写点同契约收口:WidgetPickConversationActivity 的配置
 * 写入原经 :core:data MessagingDataStore 具体类直取,改走本接口(读写同缝)。
 */
interface ConversationWidgetBindings {
    /** 取 widgetId 绑定的会话 id;未绑定返回 null。 */
    suspend fun widgetConversationId(appWidgetId: Int): String?

    /** 绑定/改绑 widgetId → 会话(id = null 解绑;配置屏的 RESULT_OK 前置写入)。 */
    suspend fun setWidgetConversationId(appWidgetId: Int, conversationId: String?)
}
