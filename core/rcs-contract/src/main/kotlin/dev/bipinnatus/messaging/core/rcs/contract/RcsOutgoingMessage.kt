package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class RcsOutgoingMessage(
    val messageId: String,
    val subId: Int,
    val toUri: String,
    val contentType: String,
    val body: String,
    val groupId: String?,
) : Parcelable
