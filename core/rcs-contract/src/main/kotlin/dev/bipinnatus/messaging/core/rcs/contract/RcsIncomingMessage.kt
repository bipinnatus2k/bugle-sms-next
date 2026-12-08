package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class RcsIncomingMessage(
    val messageId: String,
    val subId: Int,
    val fromUri: String,
    val contentType: String,
    val body: String,
    val serverTimestampMillis: Long,
    val groupId: String?,
) : Parcelable
