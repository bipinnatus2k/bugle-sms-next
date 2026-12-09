package dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.component

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId

internal const val SIM_SELECTOR_CHIP_TEST_TAG = "sim_selector_chip"
internal const val SIM_SELECTOR_DROPDOWN_TEST_TAG = "sim_selector_dropdown"

internal fun simSelectorItemTestTag(id: ParticipantId): String {
    return "sim_selector_item_${id.value}"
}
