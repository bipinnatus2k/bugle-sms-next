package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class RcsProviderCaps(
    val providerLabel: String,
    val contractVersion: Int,
    val featureFlags: Int,
    val priority: Int,
) : Parcelable
