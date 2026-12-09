package dev.bipinnatus.messaging.feature.conversation.port.data.subscription.repository

import android.Manifest.permission.MODIFY_PHONE_STATE
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import androidx.core.telephony.SubscriptionManagerCompat
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationSubscriptionLabel
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.SubId
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.Subscription
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper.ParticipantColumns
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessagingContentProvider
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import dev.bipinnatus.messaging.feature.conversation.port.debug.DebugSimEmulationMode
import dev.bipinnatus.messaging.feature.conversation.port.debug.DebugSimEmulationSource
import dev.bipinnatus.messaging.feature.conversation.port.di.core.DefaultDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.sms.MmsConfig
import dev.bipinnatus.messaging.feature.conversation.port.util.BugleGservices
import dev.bipinnatus.messaging.feature.conversation.port.util.BugleGservicesKeys
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil
import dev.bipinnatus.messaging.feature.conversation.port.util.PhoneUtils
import dev.bipinnatus.messaging.feature.conversation.port.util.core.extension.typedFlow
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal interface SubscriptionsRepository {
    fun observeActiveSubscriptions(): Flow<ImmutableList<Subscription>>

    fun observeDefaultSmsSubscriptionId(): Flow<SubId>

    fun getDefaultSmsSubscriptionId(): SubId

    fun resolveAttachmentLimit(): Int

    fun resolveMaxMessageSize(selfParticipantId: ParticipantId?): Flow<Int>
}

