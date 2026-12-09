package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dev.bipinnatus.messaging.feature.conversation.R
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.ListDetailPaneSide
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.LocalIsListDetailPane
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.LocalListDetailPaneSide
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.consumeOppositePaneInsets
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.contentSurfaceShape
import dev.bipinnatus.messaging.feature.conversation.port.ui.core.MessagingPreviewTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationDetailPlaceholder(modifier: Modifier = Modifier) {
    val title = stringResource(R.string.port_conversation_pane_title)

    CompositionLocalProvider(
        LocalIsListDetailPane provides true,
        LocalListDetailPaneSide provides ListDetailPaneSide.End,
    ) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .semantics { paneTitle = title }
                .consumeOppositePaneInsets()
                .background(MaterialTheme.colorScheme.surfaceContainer),
        ) {
            TopAppBar(
                title = {},
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.contentSurfaceShape)
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.port_conversation_detail_no_selection_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun ConversationDetailPlaceholderPreview() {
    MessagingPreviewTheme {
        ConversationDetailPlaceholder()
    }
}
