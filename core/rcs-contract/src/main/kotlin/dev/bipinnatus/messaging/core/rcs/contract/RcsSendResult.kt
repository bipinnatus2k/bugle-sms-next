package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class RcsSendResult(
    val accepted: Boolean,
    val reasonCode: Int,
    val reason: String?,
) : Parcelable
