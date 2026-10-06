package dev.bipinnatus.messaging.feature.widgets

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings

/**
 * S5 widgets 的取数缝(Hilt 图;GlanceAppWidget 非 Hilt 宿主,经
 * EntryPointAccessors 取仓库——与 :app 各 Access 同款纪律)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetsEntryPoint {
    fun conversationRepository(): ConversationRepository

    /** S7a/P6: 小部件绑定真相源(hygiene T2.3 起经 domain 契约,DataStore 不入本模块)。 */
    fun conversationWidgetBindings(): ConversationWidgetBindings
}

internal fun conversationRepository(context: Context): ConversationRepository =
    EntryPointAccessors.fromApplication(
        context.applicationContext, WidgetsEntryPoint::class.java,
    ).conversationRepository()

internal fun conversationWidgetBindings(
    context: Context,
): ConversationWidgetBindings =
    EntryPointAccessors.fromApplication(
        context.applicationContext, WidgetsEntryPoint::class.java,
    ).conversationWidgetBindings()
