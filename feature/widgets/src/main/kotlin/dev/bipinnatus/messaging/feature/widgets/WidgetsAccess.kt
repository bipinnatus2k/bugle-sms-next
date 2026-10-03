package dev.bipinnatus.messaging.feature.widgets

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.ConversationRepository

/**
 * S5 widgets 的取数缝(Hilt 图;GlanceAppWidget 非 Hilt 宿主,经
 * EntryPointAccessors 取仓库——与 :app 各 Access 同款纪律)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetsEntryPoint {
    fun conversationRepository(): ConversationRepository

    /** S7a/P6: 小部件绑定真相源(GlanceConversationWidget 读点从 legacy xml 切到本库)。 */
    fun messagingDataStore(): dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
}

internal fun conversationRepository(context: Context): ConversationRepository =
    EntryPointAccessors.fromApplication(
        context.applicationContext, WidgetsEntryPoint::class.java,
    ).conversationRepository()

internal fun messagingDataStore(
    context: Context,
): dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore =
    EntryPointAccessors.fromApplication(
        context.applicationContext, WidgetsEntryPoint::class.java,
    ).messagingDataStore()
