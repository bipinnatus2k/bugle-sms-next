package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft.model.ConversationDraftSendProtocol
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

internal interface ResolveConversationDraftSendProtocol {
    suspend operator fun invoke(
        conversationId: ConversationId?,
        draft: ConversationDraft,
    ): ConversationDraftSendProtocol
}

internal class ResolveConversationDraftSendProtocolImpl @Inject constructor(
    private val conversationsRepository: ConversationsRepository,
    private val getConversationDraftSendProtocol: GetConversationDraftSendProtocol,
) : ResolveConversationDraftSendProtocol {

    @Suppress("TooGenericExceptionCaught")
    override suspend operator fun invoke(
        conversationId: ConversationId?,
        draft: ConversationDraft,
    ): ConversationDraftSendProtocol {
        return try {
            val sendData = resolveConversationSendData(
                conversationId = conversationId,
                draft = draft,
            )

            when (sendData) {
                null -> fallbackDraftSendProtocol(draft = draft)
                else -> {
                    getConversationDraftSendProtocol(
                        draft = draft,
                        sendData = sendData,
                    )
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LogUtil.e(
                TAG,
                "Failed to resolve draft send protocol for conversation ${conversationId?.value}",
                exception,
            )

            fallbackDraftSendProtocol(draft = draft)
        }
    }

    private suspend fun resolveConversationSendData(
        conversationId: ConversationId?,
        draft: ConversationDraft,
    ): ConversationSendData? {
        return when {
            draft.hasContent && conversationId?.isNotBlank() == true -> {
                conversationsRepository.getConversationSendData(
                    conversationId = conversationId,
                    requestedSelfParticipantId = draft.selfParticipantId,
                )
            }

            else -> null
        }
    }

    private fun fallbackDraftSendProtocol(
        draft: ConversationDraft,
    ): ConversationDraftSendProtocol {
        return when {
            draft.isMms -> ConversationDraftSendProtocol.MMS
            else -> ConversationDraftSendProtocol.SMS
        }
    }

    private companion object {
        private const val TAG = "ResolveDraftSendProtocol"
    }
}
