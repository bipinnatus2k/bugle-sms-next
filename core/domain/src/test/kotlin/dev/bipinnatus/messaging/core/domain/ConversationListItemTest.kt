package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ConversationListItem 派生属性的纯判定测试(U1;零 Android,旧 getter 的等价锁定):
 *  - isGroup = participantCount > 1(ConversationListItemData.java:188-191);
 *  - snippetSenderName = 名优先、空名退号码(:251-256);
 *  - isFailed = 四态集合(:197-202,经 MessageState.fromLegacyValue 反查);
 *  - displaySnippet = 草稿优先替换摘要(ConversationListItemView.java:237-238 的取数分支)。
 */
class ConversationListItemTest {

    @Test
    fun isGroupFollowsParticipantCountOverOne() {
        assertTrue(item(participantCount = 2).isGroup)
        // 1:1 会话(count 不含 self)与零参与者行都不是群。
        assertFalse(item(participantCount = 1).isGroup)
        assertFalse(item(participantCount = 0).isGroup)
    }

    @Test
    fun snippetSenderNamePrefersFirstNameOverDisplayDestination() {
        assertEquals("Alice", item(firstName = "Alice", displayDestination = "+15550001111").snippetSenderName)
        // 名为空串按缺名处理(TextUtils.isEmpty 语义,:251-256)。
        assertEquals("+15550001111", item(firstName = "", displayDestination = "+15550001111").snippetSenderName)
        assertNull(item(firstName = null, displayDestination = null).snippetSenderName)
    }

    @Test
    fun isFailedMatchesExactlyTheLegacyFourStates() {
        assertTrue(item(messageStatus = 8).isFailed)   // OUTGOING_FAILED
        assertTrue(item(messageStatus = 9).isFailed)   // OUTGOING_FAILED_EMERGENCY_NUMBER
        assertTrue(item(messageStatus = 106).isFailed) // INCOMING_DOWNLOAD_FAILED
        assertTrue(item(messageStatus = 107).isFailed) // INCOMING_EXPIRED_OR_NOT_AVAILABLE

        // 0 = UNKNOWN(无最新消息行)与在途/成功态都不算失败。
        assertFalse(item(messageStatus = 0).isFailed)
        assertFalse(item(messageStatus = 1).isFailed)
        assertFalse(item(messageStatus = 4).isFailed)
        assertFalse(item(messageStatus = 100).isFailed)
    }

    @Test
    fun displaySnippetPrefersDraftWhenPresent() {
        val draft = item(
            showDraft = true,
            draftSnippetText = "draft",
            snippetText = "sent",
        )
        assertEquals("draft", draft.displaySnippet)

        val noDraft = item(
            showDraft = false,
            draftSnippetText = "stale draft",
            snippetText = "sent",
        )
        assertEquals("sent", noDraft.displaySnippet)
    }

    private fun item(
        participantCount: Int = 0,
        firstName: String? = null,
        displayDestination: String? = null,
        messageStatus: Int = 0,
        showDraft: Boolean = false,
        draftSnippetText: String? = null,
        snippetText: String? = null,
    ) = ConversationListItem(
        id = "1",
        participantCount = participantCount,
        snippetSenderFirstName = firstName,
        snippetSenderDisplayDestination = displayDestination,
        messageStatus = messageStatus,
        showDraft = showDraft,
        draftSnippetText = draftSnippetText,
        snippetText = snippetText,
    )
}
