package dev.bipinnatus.messaging.feature.conversation.port.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dev.bipinnatus.messaging.feature.conversation.port.domain.media.usecase.ResolveAudioDurationMillis
import dev.bipinnatus.messaging.feature.conversation.port.domain.media.usecase.ResolveAudioDurationMillisImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.attachment.mapper.ConversationVCardAttachmentUiModelMapper
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.attachment.mapper.ConversationVCardAttachmentUiModelMapperImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessageSelectionDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessageSelectionDelegateImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessagesDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessagesDelegateImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.mapper.ConversationMessageUiModelMapper
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.mapper.ConversationMessageUiModelMapperImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.delegate.ConversationMetadataDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.delegate.ConversationMetadataDelegateImpl
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.mapper.ConversationMetadataUiStateMapper
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.mapper.ConversationMetadataUiStateMapperImpl

/**
 * 移植层委托/映射器绑定。
 *
 * 装在 **ViewModelComponent**:消息委托构造注入 `SavedStateHandle`(窗口状态
 * 进程死亡恢复),该绑定只在 ViewModel 组件内可用;VM 注入的委托/映射器同组件解析。
 */
@Module
@InstallIn(ViewModelComponent::class)
internal abstract class PortDelegateBindings {

    @Binds
    abstract fun bindConversationMessagesDelegate(
        impl: ConversationMessagesDelegateImpl,
    ): ConversationMessagesDelegate

    @Binds
    abstract fun bindConversationMetadataDelegate(
        impl: ConversationMetadataDelegateImpl,
    ): ConversationMetadataDelegate

    @Binds
    abstract fun bindConversationMessageSelectionDelegate(
        impl: ConversationMessageSelectionDelegateImpl,
    ): ConversationMessageSelectionDelegate

    @Binds
    abstract fun bindConversationMessageUiModelMapper(
        impl: ConversationMessageUiModelMapperImpl,
    ): ConversationMessageUiModelMapper

    @Binds
    abstract fun bindConversationVCardAttachmentUiModelMapper(
        impl: ConversationVCardAttachmentUiModelMapperImpl,
    ): ConversationVCardAttachmentUiModelMapper

    @Binds
    abstract fun bindConversationMetadataUiStateMapper(
        impl: ConversationMetadataUiStateMapperImpl,
    ): ConversationMetadataUiStateMapper

    @Binds
    abstract fun bindResolveAudioDurationMillis(
        impl: ResolveAudioDurationMillisImpl,
    ): ResolveAudioDurationMillis
}
