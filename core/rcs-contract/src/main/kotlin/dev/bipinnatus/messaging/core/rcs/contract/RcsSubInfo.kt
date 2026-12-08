package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class RcsSubInfo(
    val subId: Int,
    val slotIndex: Int,
    val msisdn: String?,
    val imsi: String?,
    val mccMnc: String?,
) : Parcelable
