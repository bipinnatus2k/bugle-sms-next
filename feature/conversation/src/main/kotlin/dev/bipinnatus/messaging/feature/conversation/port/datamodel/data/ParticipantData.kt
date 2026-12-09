package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

/**
 * 移植兼容 DTO:上游 `ParticipantData` 在本仓的最小等价物。
 *
 * P0 只需 `subId`;字段随移植推进按上游读取面补(displayName / destination 等)。
 */
internal data class ParticipantData(
    val participantId: String? = null,
    val subId: Int = DEFAULT_SELF_SUB_ID,
    val displayName: String? = null,
    val normalizedDestination: String? = null,
    val sendDestination: String? = null,
) {
    companion object {
        /** 与上游 `MmsManager.DEFAULT_SUB_ID` 对齐。 */
        const val DEFAULT_SELF_SUB_ID = -1
        const val OTHER_THAN_SELF_SUB_ID = DEFAULT_SELF_SUB_ID - 1
    }
}
