package dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model

import kotlinx.serialization.Serializable

@JvmInline
@Serializable
internal value class SubId(
    val value: Int,
)
