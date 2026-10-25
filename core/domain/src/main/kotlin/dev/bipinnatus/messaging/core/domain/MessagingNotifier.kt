package dev.bipinnatus.messaging.core.domain

/**
 * 消息通知域契约(S4):消息/失败通知的唯一现代来源(聚合、快捷回复、错误提示;
 * 渠道化声音/振动)。取代 legacy `BugleNotifications` 的运行时角色——legacy 类退化为
 * 转发壳(收口点,防双通知),S7 随 :legacy 删除。
 *
 * 语义锚点:
 *  - 未读查询 = 旧 getNotificationQuerySql 的 WHERE:status ∈ {100, 101} AND seen = 0
 *    (ConversationMessageData.java:629-639);
 *  - 失败查询 = 旧 FailedMessageQuery:status ∈ {8, 106}(NotificationState.java:50-56);
 *  - 聚焦会话抑制 = 旧 DataModel 聚焦检查(BugleNotifications 过滤打开中的会话);
 *  - 快捷回复 = 旧 UIIntents.getPendingIntentForSendingMessageToConversation
 *    (RemoteInputEntrypointActivity + ACTION_SENDTO,extras 携 conversation/self/mms)。
 * Wear 分束页不迁移(范围剪裁)。
 */
interface MessagingNotifier {

    /**
     * 重建消息通知(未读聚合)。[conversationId] 非空 = 旧单会话覆盖路径(仅刷新该会话
     * 相关通知);[silent] = true 时不响铃(旧 silent 语义,已读回写等场景)。
     */
    suspend fun updateMessages(silent: Boolean, conversationId: String? = null)

    /** 重建发送/下载失败通知(旧 UPDATE_ERRORS 覆盖)。 */
    suspend fun updateErrors(silent: Boolean)

    /**
     * 会话全部消息标已读后刷新通知(旧 markMessagesAsRead 的通知面;DB/telephony 写由
     * 调用方负责——S12 起为 RoomConversationRepository 的 Room 直写链,此处只取消/重建)。
     */
    suspend fun refreshAfterMarkRead(conversationId: String)

    /** 全部标已见后清消息通知(旧 markAllMessagesAsSeen,启动接收器调用)。 */
    suspend fun refreshAfterMarkAllSeen()

    /**
     * 删除一个会话的专用通知渠道(S12 会话删除尾腿;旧 DeleteConversationAction →
     * NotificationsUtil.deleteNotificationChannel,src/.../util/NotificationsUtil.kt:60-64)。
     * 渠道 id = conversationId 原样(PeopleAndOptionsActivity 的创建约定同源);渠道不存在时
     * 平台 no-op。
     */
    suspend fun deleteConversationChannel(conversationId: String)
}
