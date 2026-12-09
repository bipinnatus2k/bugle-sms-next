package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 会话消息的窗口读仓库(会话页移植 14 票)。
 *
 * 与 [ConversationRepository] 分开成独立接口:窗口读只有会话页需要,分页/列表/搜索
 * 等既有消费方不被迫实现或感知;Room 实现同时实现两个接口,由 `:core:data` 的 DI
 * 绑定同一单例。
 *
 * 语义锚 = 上游 `ConversationsRepository.getConversationMessages(conversationId,
 * windows: Flow<Request>)`:`requests` 的每次发射触发一次窗口重查(后到的请求取消
 * 前一个未完成的查询),行过滤与分页流同一谓词(非草稿 + 垃圾/分析排除),
 * 排序键 `(received_timestamp, _id)` 与 [ConversationRepository.readMessageStreamOrder]
 * 同一条全序。
 */
interface ConversationWindowRepository {

    /**
     * 观察一个会话在给定窗口请求下的消息窗口;行集/过滤契约见类注释。
     *
     * 窗口行按**旧→新**返回;`hasOlder/hasNewer` 用多取一行证明;
     * 窗口未覆盖最新消息时 `latestMessage` 给出会话当前最新一条。
     */
    fun observeMessagesWindow(
        conversationId: String,
        requests: Flow<MessageWindowRequest>,
    ): Flow<MessageWindow>
}
