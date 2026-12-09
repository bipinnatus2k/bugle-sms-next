package dev.bipinnatus.messaging.feature.conversation.port.ui.common.components

import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalIsListDetailPane = staticCompositionLocalOf { false }

internal val LocalListDetailPaneSide = staticCompositionLocalOf<ListDetailPaneSide?> { null }
