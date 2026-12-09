package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.SubId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessageTextStats
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft.model.ConversationDraftSendProtocol
import dev.bipinnatus.messaging.feature.conversation.port.sms.MmsSmsUtils
import dev.bipinnatus.messaging.feature.conversation.port.sms.MmsUtils
import javax.inject.Inject

internal fun interface GetConversationDraftSendProtocol {
    operator fun invoke(
        draft: ConversationDraft,
        sendData: ConversationSendData,
    ): ConversationDraftSendProtocol
}

internal class GetConversationDraftSendProtocolImpl @Inject constructor() :
    GetConversationDraftSendProtocol {

    override operator fun invoke(
        draft: ConversationDraft,
        sendData: ConversationSendData,
    ): ConversationDraftSendProtocol {
        return when {
            shouldSendAsMms(
                draft = draft,
                sendData = sendData,
            ) -> ConversationDraftSendProtocol.MMS

            else -> ConversationDraftSendProtocol.SMS
        }
    }

    private fun shouldSendAsMms(
        draft: ConversationDraft,
        sendData: ConversationSendData,
    ): Boolean {
        val selfSubId = sendData.selfSubId
        val conversationMetadata = sendData.metadata

        val groupConversationRequiresMms = conversationMetadata.isGroupConversation &&
            MmsUtils.groupMmsEnabled(selfSubId.value)

        val emailAddressRequiresMms = MmsSmsUtils.getRequireMmsForEmailAddress(
            conversationMetadata.includeEmailAddress,
            selfSubId.value,
        )

        return when {
            draft.attachments.isNotEmpty() -> true
            draft.subjectText.isNotBlank() -> true
            groupConversationRequiresMms -> true
            emailAddressRequiresMms -> true

            else -> {
                messageLengthRequiresMms(
                    messageText = draft.messageText,
                    selfSubId = selfSubId,
                )
            }
        }
    }

    private fun messageLengthRequiresMms(
        messageText: String,
        selfSubId: SubId,
    ): Boolean {
        return MessageTextStats()
            .apply {
                updateMessageTextStats(selfSubId.value, messageText)
            }
            .messageLengthRequiresMms
    }
}
