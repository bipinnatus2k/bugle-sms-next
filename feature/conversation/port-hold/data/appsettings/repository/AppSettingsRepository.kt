package dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.repository

import android.content.Context
import dev.bipinnatus.messaging.feature.conversation.port.R
import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.model.AppBooleanPref
import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.model.AppSettings
import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.model.LinkOpeningMode
import dev.bipinnatus.messaging.feature.conversation.port.data.debug.DebugFeaturesProvider
import dev.bipinnatus.messaging.feature.conversation.port.di.core.IoDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.util.BuglePrefs
import dev.bipinnatus.messaging.feature.conversation.port.util.PhoneUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal interface AppSettingsRepository {
    suspend fun getAppSettings(): AppSettings
    suspend fun isYouTubeLinkPreviewsEnabled(): Boolean
    suspend fun getLinkOpeningMode(): LinkOpeningMode
    suspend fun setBooleanPref(pref: AppBooleanPref, enabled: Boolean)
    suspend fun setLinkOpeningMode(mode: LinkOpeningMode)
}

