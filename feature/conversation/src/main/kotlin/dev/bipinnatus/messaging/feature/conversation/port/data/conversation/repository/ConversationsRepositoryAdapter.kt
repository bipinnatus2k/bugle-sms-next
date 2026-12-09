package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import androidx.core.net.toUri
import dev.bipinnatus.messaging.core.domain.ContentTypes
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.ConversationWindowRepository
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.MessageStreamOrder
import dev.bipinnatus.messaging.core.domain.MessageWindow
import dev.bipinnatus.messaging.core.domain.MessageWindowRequest
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessageDetailsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagePosition
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindow
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindowRequest
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationComposerAvailability
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationParticipantsData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.MessagePartData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 上游 `ConversationsRepository` 的适配实现:**不复制上游 600 行 ContentProvider/Cursor
 * 查询**,全部语义落到本仓 `:core:domain` 的三个仓储接口上。
 *
 * 映射原则(13/14 票 + 03 票数据缝):
 *  - 元数据 = 现有 title/options/participants/selfParticipants 四条流的组合投影
 *    (不新增合并域接口);
 *  - 消息窗口 = `ConversationWindowRepository.observeMessagesWindow` 的窗口流,
 *    逐行映射为本仓兼容 DTO `ConversationMessageData`(上游 UI 契约);
 *  - 动作 = `MessageRepository`(删除/重发/下载)与 `ConversationRepository`
 *    (归档/删除/已读)直传;
 *  - 上游非挂起动作(fire-and-forget)在本仓是挂起调用 → 通过内部 IO 域发射,
 *    保持上游调用点的同步签名;
 *  - 本仓没有的能力(置顶/未读/self 切换/消息详情)显式降级为 no-op/null 并注明
 *    ——对应 UI 均在排除面或后续票。
 */
internal class ConversationsRepositoryAdapter @Inject constructor(
    private val conversations: ConversationRepository,
    private val windows: ConversationWindowRepository,
    private val messages: MessageRepository,
) : ConversationsRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun getConversationMetadata(conversationId: ConversationId): Flow<ConversationMetadata?> {
        val id = conversationId.value
        return combine(
            conversations.observeConversationTitle(id),
            conversations.observeConversationOptions(id),
            conversations.observeConversationParticipants(id),
            conversations.observeConversationSelfParticipants(id),
        ) { title, options, participants, selfParticipants ->
            buildMetadata(
                conversationId = conversationId,
                title = title,
                options = options,
                participants = participants,
                selfParticipants = selfParticipants,
            )
        }
    }

    override suspend fun getConversationMetadataSnapshot(
        conversationId: ConversationId,
    ): ConversationMetadata? {
        return getConversationMetadata(conversationId).first()
    }

    override fun getConversationMessages(
        conversationId: ConversationId,
        windows: Flow<ConversationMessagesWindowRequest>,
    ): Flow<ConversationMessagesWindow> {
        val id = conversationId.value
        return this.windows
            .observeMessagesWindow(conversationId = id, requests = windows.map { it.toDomain() })
            .combine(conversations.observeConversationParticipants(id)) { window, participants ->
                window.toData(participants)
            }
    }

    override suspend fun getConversationSendData(
        conversationId: ConversationId,
        requestedSelfParticipantId: ParticipantId?,
    ): ConversationSendData? {
        val metadata = getConversationMetadataSnapshot(conversationId) ?: return null
        val participants = conversations.observeConversationParticipants(conversationId.value).first()
        val selfParticipant = conversations.observeConversationSelfParticipants(conversationId.value)
            .first()
            .firstOrNull()

        return ConversationSendData(
            metadata = metadata,
            participants = ConversationParticipantsData(
                participants = participants.map { it.toData() },
            ),
            selfParticipant = selfParticipant?.toData(),
        )
    }

    /**
     * 单条消息读取:上游只给消息详情屏用(未移植)。窗口路径不提供 O(1) 单条读,
     * 本仓 `:core:domain` 也没有该接口 —— 显式 null,消息详情票再补。
     */
    override suspend fun getConversationMessage(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessageData? = null

    override suspend fun getMessagePosition(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessagePosition? {
        val order = conversations.readMessageStreamOrder(conversationId.value)
        val item = order.firstOrNull { it.messageId == messageId.value } ?: return null

        return ConversationMessagePosition(
            messageId = messageId,
            receivedTimestamp = item.receivedTimestamp,
        )
    }

    override fun deleteMessages(messageIds: Collection<MessageId>) {
        scope.launch { messages.deleteMessages(messageIds.map { it.value }) }
    }

    override fun downloadMessage(messageId: MessageId) {
        scope.launch { messages.redownloadMms(messageId.value) }
    }

    override suspend fun getMessageDetails(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessageDetailsResult? = null

    override fun resendMessage(messageId: MessageId) {
        scope.launch { messages.resendMessage(messageId.value) }
    }

    override suspend fun archiveConversation(conversationId: ConversationId) {
        conversations.archiveConversation(conversationId.value)
    }

    override suspend fun unarchiveConversation(conversationId: ConversationId) {
        conversations.unarchiveConversation(conversationId.value)
    }

    /** 本仓无置顶语义(旧置顶列未入域);归档撤销的"恢复置顶"分支按未置顶处理。 */
    override suspend fun isConversationPinned(conversationId: ConversationId): Boolean = false

    override suspend fun pinConversation(conversationId: ConversationId) = Unit

    override suspend fun unpinConversation(conversationId: ConversationId) = Unit

    override suspend fun markConversationRead(conversationId: ConversationId) {
        conversations.markConversationRead(conversationId.value)
    }

    /** 本仓无"标未读"语义(旧库 read 列由 UI 读态写入);显式 no-op。 */
    override suspend fun markConversationUnread(conversationId: ConversationId) = Unit

    override fun deleteConversation(conversationId: ConversationId, cutoffTimestamp: Long) {
        scope.launch {
            conversations.deleteConversations(
                listOf(ConversationDeletion(conversationId.value, cutoffTimestamp)),
            )
        }
    }

    override fun deleteConversations(cutoffTimestampsByConversationId: Map<ConversationId, Long>) {
        scope.launch {
            conversations.deleteConversations(
                cutoffTimestampsByConversationId.map { (id, cutoff) ->
                    ConversationDeletion(id.value, cutoff)
                },
            )
        }
    }

    /** SIM 选择在排除面(底栏保留本仓实现);self 切换不落库。 */
    override suspend fun setConversationSelfId(conversationId: ConversationId, selfId: ParticipantId) = Unit

    // ------------------------------------------------------------------
    // 映射
    // ------------------------------------------------------------------

    private fun buildMetadata(
        conversationId: ConversationId,
        title: String?,
        options: ConversationOptions?,
        participants: List<Participant>,
        selfParticipants: List<Participant>,
    ): ConversationMetadata {
        val selfIds = selfParticipants.mapTo(HashSet()) { it.id }
        val others = participants.filter { it.id !in selfIds }
        val isGroup = others.size > 1
        val other = others.singleOrNull()

        return ConversationMetadata(
            conversationName = title.orEmpty(),
            // 上游 self 用于底栏 SIM 选择(排除面);保留首个 self 的 id 供顶栏展示判断。
            selfParticipantId = ParticipantId.fromOrNull(selfParticipants.firstOrNull()?.id),
            isGroupConversation = isGroup,
            includeEmailAddress = false,
            participantCount = others.size,
            otherParticipantDisplayDestination = other?.displayDestination,
            otherParticipantNormalizedDestination = other?.normalizedDestination,
            otherParticipantContactLookupKey = null,
            otherParticipantPhotoUri = other?.profilePhotoUri,
            isArchived = options?.archived == true,
            isBlocked = other?.blocked == true,
            isSnoozed = false,
            composerAvailability = ConversationComposerAvailability.Editable,
            sortTimestamp = options?.sortTimestamp ?: 0L,
        )
    }

    private fun Participant.toData(): ParticipantData {
        return ParticipantData(
            participantId = id,
            subId = subscriptionId,
            displayName = fullName,
            normalizedDestination = normalizedDestination,
            sendDestination = sendDestination,
        )
    }

    private fun ConversationMessagesWindowRequest.toDomain(): MessageWindowRequest {
        return when (this) {
            is ConversationMessagesWindowRequest.Newest -> {
                MessageWindowRequest.Newest(size = size)
            }

            is ConversationMessagesWindowRequest.Around -> {
                MessageWindowRequest.Around(
                    position = MessageStreamOrder(
                        messageId = position.messageId.value,
                        receivedTimestamp = position.receivedTimestamp,
                    ),
                    olderSize = olderSize,
                    newerSize = newerSize,
                )
            }
        }
    }

    private fun MessageWindowRequest.toData(): ConversationMessagesWindowRequest {
        return when (this) {
            is MessageWindowRequest.Newest -> {
                ConversationMessagesWindowRequest.Newest(size = size)
            }

            is MessageWindowRequest.Around -> {
                ConversationMessagesWindowRequest.Around(
                    position = ConversationMessagePosition(
                        messageId = MessageId(position.messageId),
                        receivedTimestamp = position.receivedTimestamp,
                    ),
                    olderSize = olderSize,
                    newerSize = newerSize,
                )
            }
        }
    }

    private fun MessageWindow.toData(participants: List<Participant>): ConversationMessagesWindow {
        val participantsById = participants.associateBy { it.id }
        val data = messages.mapIndexed { index, message ->
            message.toData(
                participantsById = participantsById,
                canClusterWithPrevious = messages.getOrNull(index - 1)
                    ?.let { sameCluster(it, message) } == true,
                canClusterWithNext = messages.getOrNull(index + 1)
                    ?.let { sameCluster(message, it) } == true,
            )
        }

        return ConversationMessagesWindow(
            request = request.toData(),
            messages = data,
            hasOlder = hasOlder,
            hasNewer = hasNewer,
            latestMessage = latestMessage?.toData(
                participantsById = participantsById,
                canClusterWithPrevious = false,
                canClusterWithNext = false,
            ),
        )
    }

    private fun Message.toData(
        participantsById: Map<String, Participant>,
        canClusterWithPrevious: Boolean,
        canClusterWithNext: Boolean,
    ): ConversationMessageData {
        val sender = senderParticipantId?.let(participantsById::get)

        val parts = buildList {
            text?.takeIf { it.isNotEmpty() }?.let { body ->
                add(MessagePartData(contentType = ContentTypes.TEXT_PLAIN, text = body))
            }
            attachments.forEach { attachment ->
                add(
                    MessagePartData(
                        partId = attachment.partId,
                        contentUri = attachment.uri.toUri(),
                        contentType = attachment.contentType,
                        width = attachment.width ?: 0,
                        height = attachment.height ?: 0,
                    ),
                )
            }
        }

        return ConversationMessageData(
            messageId = id,
            conversationId = conversationId,
            participantId = senderParticipantId,
            selfParticipantId = selfId,
            text = text,
            parts = parts.ifEmpty { null },
            sentTimeStamp = sentTimestamp,
            receivedTimeStamp = receivedTimestamp,
            status = state.legacyValue,
            isIncoming = state.isIncoming,
            isSms = protocol == Protocol.SMS,
            isMms = protocol == Protocol.MMS,
            isMmsNotification = protocol == Protocol.MMS_PUSH_NOTIFICATION,
            senderDisplayName = sender?.fullName,
            senderProfilePhotoUri = sender?.profilePhotoUri?.toUri(),
            senderContactId = sender?.contactId ?: UNKNOWN_CONTACT_ID,
            senderContactLookupKey = null,
            senderNormalizedDestination = sender?.normalizedDestination,
            canClusterWithPreviousMessage = canClusterWithPrevious,
            canClusterWithNextMessage = canClusterWithNext,
            canCopyMessageToClipboard = text?.isNotEmpty() == true &&
                (!state.isIncoming || state == MessageState.INCOMING_COMPLETE),
            canForwardMessage = state == MessageState.OUTGOING_COMPLETE ||
                state == MessageState.OUTGOING_DELIVERED ||
                state == MessageState.INCOMING_COMPLETE,
            showDownloadMessage = state == MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD ||
                state == MessageState.INCOMING_DOWNLOAD_FAILED,
            showResendMessage = state == MessageState.OUTGOING_FAILED,
            smsMessageSize = (mmsSizeBytes ?: 0L).toInt(),
            mmsExpiry = mmsExpiry ?: 0L,
            mmsSubject = mmsSubject,
        )
    }

    private fun sameCluster(older: Message, newer: Message): Boolean {
        return older.senderParticipantId == newer.senderParticipantId &&
            older.state.isIncoming == newer.state.isIncoming &&
            older.selfId == newer.selfId &&
            newer.receivedTimestamp - older.receivedTimestamp <= CLUSTER_WINDOW_MILLIS
    }

    private companion object {
        /** 旧 `ConversationMessageData.canCluster` 的 60 秒窗口。 */
        const val CLUSTER_WINDOW_MILLIS = 60_000L

        /** 旧 `ParticipantData` 的未知联系人哨兵(UI 判 `contactId >= 0` 才可点名片)。 */
        const val UNKNOWN_CONTACT_ID = -1L
    }
}
