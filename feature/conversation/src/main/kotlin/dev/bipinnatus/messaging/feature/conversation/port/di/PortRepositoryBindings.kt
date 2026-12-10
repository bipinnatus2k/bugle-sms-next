package dev.bipinnatus.messaging.feature.conversation.port.di

import android.content.ClipboardManager
import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.repository.AppSettingsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.repository.AppSettingsRepositoryAdapter
import dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.repository.BlockedParticipantsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.repository.BlockedParticipantsRepositoryAdapter
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.event.ConversationArchiveEvents
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.event.ConversationArchiveEventsImpl
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationVCardMetadataRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationVCardMetadataRepositoryAdapter
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepositoryAdapter
import dev.bipinnatus.messaging.feature.conversation.port.data.media.repository.ConversationAttachmentsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.media.repository.ConversationAttachmentsRepositoryAdapter
import dev.bipinnatus.messaging.feature.conversation.port.di.core.DefaultDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.IoDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MainDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.ArchiveConversation
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.ArchiveConversationImpl
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.CheckConversationActionRequirements
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.CheckConversationActionRequirementsImpl
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.UnarchiveConversation
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.UnarchiveConversationImpl
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * 移植层的数据接口绑定:上游仓储/用例/事件接口 → 本仓适配实现。
 *
 * 适配实现依赖的域接口由 `:core:data` 的 `DataModule` 供给。
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class PortRepositoryBindings {

    @Binds
    @Singleton
    abstract fun bindConversationsRepository(
        impl: ConversationsRepositoryAdapter,
    ): ConversationsRepository

    @Binds
    @Singleton
    abstract fun bindAppSettingsRepository(
        impl: AppSettingsRepositoryAdapter,
    ): AppSettingsRepository

    @Binds
    @Singleton
    abstract fun bindConversationVCardMetadataRepository(
        impl: ConversationVCardMetadataRepositoryAdapter,
    ): ConversationVCardMetadataRepository

    @Binds
    @Singleton
    abstract fun bindBlockedParticipantsRepository(
        impl: BlockedParticipantsRepositoryAdapter,
    ): BlockedParticipantsRepository

    @Binds
    @Singleton
    abstract fun bindConversationAttachmentsRepository(
        impl: ConversationAttachmentsRepositoryAdapter,
    ): ConversationAttachmentsRepository

    @Binds
    @Singleton
    abstract fun bindConversationArchiveEvents(
        impl: ConversationArchiveEventsImpl,
    ): ConversationArchiveEvents

    @Binds
    abstract fun bindArchiveConversation(impl: ArchiveConversationImpl): ArchiveConversation

    @Binds
    abstract fun bindUnarchiveConversation(impl: UnarchiveConversationImpl): UnarchiveConversation

    @Binds
    abstract fun bindCheckConversationActionRequirements(
        impl: CheckConversationActionRequirementsImpl,
    ): CheckConversationActionRequirements
}

/**
 * 移植层的通用依赖供给:
 * - 上游委托构造注入的调度器位(本仓各模块无 `@Qualifier` 标注);
 * - 选择态委托注入的系统 `ClipboardManager`(上游由 :app 的 DI 提供)。
 */
@Module
@InstallIn(SingletonComponent::class)
internal object PortPlatformModule {

    @Provides
    @IoDispatcher
    fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @DefaultDispatcher
    fun defaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @MainDispatcher
    fun mainDispatcher(): CoroutineDispatcher = Dispatchers.Main.immediate

    @Provides
    @MessagingDbDispatcher
    fun messagingDbDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    fun clipboardManager(@ApplicationContext context: Context): ClipboardManager {
        return context.getSystemService(ClipboardManager::class.java)
    }
}
