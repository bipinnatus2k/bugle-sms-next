package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 消息仓库(phase-5 U2):发送与草稿的写路径。
 *
 * S9/T3.2+T3.3 起五方法全部 **:core:data Room 直写**(SyncConversationOrchestrator;
 * SMS broadcast/单发分流、MMS 占位、清草稿三态、双库事务、telephony 行经 gateway、
 * 队列扳机经调用方注入)——legacy 委托缝(LegacyMessagingOperations)随之删除,
 * ADR-0001 绞杀写路径收官。
 */
interface MessageRepository {

    /**
     * 发送一条消息(SMS 文本;MMS 附件走 [OutgoingMessage.attachments],经同一入口
     * 按部件组装)。挂起即完成入队——实际事务在工作线程,发送状态由
     * [ConversationRepository.observeMessages] 的状态机流转呈现(Y3 引擎)。
     */
    suspend fun sendMessage(message: OutgoingMessage)

    /**
     * 按收件人串发送(S9/T3.4:快捷回复/外部拉起路径,会话可能尚不存在)——收件人
     * 规范化 → sanitize → telephony 线程 → 会话 get-or-create → [sendMessage] 全链
     * (旧四参 InsertNewMessageAction 入口 + createMessage 的收口)。
     */
    suspend fun sendMessageToRecipients(
        recipientsJoined: String,
        body: String,
        subject: String?,
        subId: Int,
    )

    /**
     * 保存草稿(旧退出会话页时的 onExit 写路径)。空文本按旧语义**清除**草稿
     * (updateDraftMessageData 的 CLEAR 分支,WriteDraftMessageAction.java:39-52)。
     */
    suspend fun saveDraft(conversationId: String, text: String)

    /** 删除一条消息(S7a.5 P-B;S9/T3.2 核心直写,语义锚见 SyncConversationOrchestrator.deleteMessage)。 */
    suspend fun deleteMessage(messageId: String)

    /** 重发一条失败消息(S7a.5 P-B;S9/T3.2 核心直写,仅 OUTGOING_FAILED 态)。 */
    suspend fun resendMessage(messageId: String)

    /** 手动下载一条彩信(S7a.5 P-B;S9/T3.2 核心直写,通知无条件刷新)。 */
    suspend fun redownloadMms(messageId: String)

    /**
     * 批量删除消息(会话页移植 13 票:上游选择态一次删除多条)。
     *
     * 缺省实现按 [deleteMessage] 逐条(语义等价);Room 实现覆盖为**单事务**
     * (旧多选删除逐条入队,但同批 UI 操作应原子落库)。
     */
    suspend fun deleteMessages(messageIds: Collection<String>) {
        messageIds.forEach { deleteMessage(it) }
    }

    /**
     * 消息在其会话分页序里的行位(0 = 最新;会话页移植 13 票:上游 `getMessagePosition`
     * 的点查等价物,替代 `readMessageStreamOrder` 全量快照)。
     *
     * 缺省返回 null(测试 fake 可覆盖);Room 实现用 COUNT 点查。
     */
    suspend fun messageStreamIndex(conversationId: String, messageId: String): Int? = null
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
 * @property forceMms       强制 MMS 分流(S9/T3.4:NoConfirmation 的 REQUIRES_MMS 直传,
 *                          主题可空的 MMS;缺省 false = 按附件/主题自动分流)。
 */
data class OutgoingMessage(
    val conversationId: String,
    val body: String,
    val subject: String? = null,
    val subId: Int = -1,
    val attachments: List<OutgoingAttachment> = emptyList(),
    val forceMms: Boolean = false,
)

/** 附件引用(选中即有的最小面;缩放/尺寸写回是发送管线的事)。 */
data class OutgoingAttachment(
    val uri: String,
    val contentType: String,
)
