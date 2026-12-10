package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.attachment.ConversationVCardAttachmentMetadata
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * `ConversationVCardMetadataRepository` 的移植适配实现。
 *
 * 本仓没有 vCard 解析/缓存数据面(旧 `VCardEntryRepository` 未迁移;vCard 详情屏也在
 * 排除面)。会话页对 vCard 附件只渲染通用卡片:这里恒发 [ConversationVCardAttachmentMetadata.Missing],
 * 上游 mapper 会落到"点击提示"占位文案。若后续接入 vCard 解析,只改本实现。
 */
internal class ConversationVCardMetadataRepositoryAdapter @Inject constructor() :
    ConversationVCardMetadataRepository {

    override fun observeAttachmentMetadata(
        contentUri: String?,
        refreshes: Flow<Unit>,
    ): Flow<ConversationVCardAttachmentMetadata> {
        return flowOf(ConversationVCardAttachmentMetadata.Missing)
    }
}
