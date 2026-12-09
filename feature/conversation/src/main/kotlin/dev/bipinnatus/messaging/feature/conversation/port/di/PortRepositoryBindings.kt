package dev.bipinnatus.messaging.feature.conversation.port.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepositoryAdapter
import javax.inject.Singleton

/**
 * 移植层的数据接口绑定:上游 `ConversationsRepository` → 本仓适配实现。
 *
 * 适配实现依赖的三个域接口由 `:core:data` 的 `DataModule` 供给
 * (`ConversationRepository` / `ConversationWindowRepository` / `MessageRepository`)。
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class PortRepositoryBindings {

    @Binds
    @Singleton
    abstract fun bindConversationsRepository(
        impl: ConversationsRepositoryAdapter,
    ): ConversationsRepository
}
