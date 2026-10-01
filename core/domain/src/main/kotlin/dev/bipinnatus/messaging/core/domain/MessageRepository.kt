package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 消息仓库(phase-5 U2):发送与草稿的写路径。
 *
 * 与 [ConversationRepository] 同一委托纪律:读路径 Room Flow,写路径**委托 legacy Action
 * 入队**([LegacyMessagingOperations] 缝,:app 的 `LegacyMessagingModule` 绑定实现,逐行
 * 调旧公开静态入口)——InsertNewMessageAction 的事务/telephony 双写/通知/队列扳机副作用
 * 全部零漂移,Phase 7 DB 写路径统一时换实现。
 */
interface MessageRepository {

    /**
     * 发送一条消息(SMS 文本;MMS 附件走 [OutgoingMessage.attachments],经同一 legacy
     * 入口按部件组装)。挂起即完成入队——实际事务在 ActionService 工作线程,发送状态由
     * [ConversationRepository.observeMessages] 的状态机流转呈现(Y3 引擎)。
     */
    suspend fun sendMessage(message: OutgoingMessage)

    /**
     * 保存草稿(旧退出会话页时的 onExit 写路径)。空文本按旧语义**清除**草稿
     * (updateDraftMessageData 的 CLEAR 分支,WriteDraftMessageAction.java:39-52)。
     */
    suspend fun saveDraft(conversationId: String, text: String)
}

/**
 * 一条待发消息(领域侧的发送请求;legacy MessageData 由适配层组装,零漂移)。
 *
 * 收件人**不在请求里**:仓库实现从参与者表解析(与旧 recipients 串同源,U2 报告)。
 *
 * @property conversationId 目标会话(已存在;新会话由选人流程先 GetOrCreate,U3)。
 * @property body           文本正文。
 * @property subject        MMS 主题(SMS 为 null)。
 * @property subId          发送订阅;-1 = 系统默认(旧 DEFAULT_SELF_SUB_ID 语义)。
 * @property attachments    附件 uri+类型(MMS;SMS 为空列表;U4 接入)。
 */
data class OutgoingMessage(
    val conversationId: String,
    val body: String,
    val subject: String? = null,
    val subId: Int = -1,
    val attachments: List<OutgoingAttachment> = emptyList(),
)

/** 附件引用(选中即有的最小面;缩放/尺寸写回是发送管线的事)。 */
data class OutgoingAttachment(
    val uri: String,
    val contentType: String,
)

/**
 * legacy 发送/草稿操作缝(实现 = :app `LegacyMessagingModule`,锚定旧公开静态入口;
 * Phase 7 换等价实现)。
 */
interface LegacyMessagingOperations {

    /**
     * 旧调用点:ConversationData.sendMessage(ConversationData.java:568-576)→
     * [InsertNewMessageAction.insertNewMessage](InsertNewMessageAction.java:69-75)。
     * Action 体 = SMS/MMS 分流(按部件/收件人数)+ 双库事务 + 队列扳机(W1b §6.1)。
     */
    fun sendMessage(subId: Int, recipientsJoined: String, text: String, subject: String?)

    /**
     * 旧调用点:ConversationFragment.onExit(flush draft)→ WriteDraftMessageAction
     * (WriteDraftMessageAction.java:39-52)。text 为空串时适配层组装空 MessageData,
     * 落库侧按旧 CLEAR 语义清除草稿。
     */
    fun saveDraft(conversationId: String, text: String)
}
