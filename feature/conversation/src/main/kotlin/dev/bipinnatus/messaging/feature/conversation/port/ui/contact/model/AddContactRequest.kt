package dev.bipinnatus.messaging.feature.conversation.port.ui.contact.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class AddContactRequest(
    val destination: String,
    val avatarUri: String?,
)
