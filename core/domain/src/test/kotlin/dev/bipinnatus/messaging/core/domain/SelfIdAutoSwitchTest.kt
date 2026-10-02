package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * auto-switch 六分支锁定(S6/C4;语义锚 = BugleDatabaseOperations.addSelfIdAutoSwitchInfoToContentValues,
 * src/com/android/messaging/datamodel/BugleDatabaseOperations.java:603-645)。每条用例的
 * 行级事实取自 W1c 特征测试的双卡场景(SUB_ID_1 = 默认 SMS 订阅,SUB_ID_2 = 第二卡)。
 */
class SelfIdAutoSwitchTest {

    // ---- 分支 1:非入向(:606-608)--------------------------------------------------

    @Test
    fun outgoingMessageNeverSwitches() {
        // 双卡全真:出向消息一律不切(:606-608 在最前,短路其余分支)。
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = false,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    // ---- 分支 2:self id 缺席(:610-615)--------------------------------------------

    @Test
    fun missingMessageSelfDoesNotSwitch() {
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = false,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    @Test
    fun missingConversationSelfDoesNotSwitch() {
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = false,
                messageSelfSlotActive = true,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    // ---- 分支 3:消息订阅不活跃(:629-632)------------------------------------------

    @Test
    fun inactiveMessageSubscriptionDoesNotSwitch() {
        // W1c 负例:系统已不再报 SUB_ID_2 活跃(行 slot = -1)→ 会话 self 不动。
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = false,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    // ---- 分支 4:消息未绑定订阅(:633-636)------------------------------------------

    @Test
    fun unboundMessageSubscriptionDoesNotSwitch() {
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = SelfIdAutoSwitch.DEFAULT_SELF_SUB_ID,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    // ---- 分支 5:会话有效订阅 != 消息订阅 → 切(:638-643)---------------------------

    @Test
    fun differentEffectiveSubscriptionSwitches() {
        // W1c 正例:会话建在默认 self(有效订阅 = 系统默认 SMS = 1),消息来自 SIM 2 → 切。
        assertTrue(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    @Test
    fun unboundConversationUsesSystemDefaultForComparison() {
        // 会话 self 未绑定(-1)时有效订阅 = 系统默认 SMS 订阅(调用方已解析为 1);
        // 消息同在默认订阅 1 → 不切(比较发生在有效值上,旧 :638-641)。
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = 1,
                conversationSelfEffectiveSubId = 1,
            ),
        )
    }

    // ---- 分支 6:有效订阅相同(:644)------------------------------------------------

    @Test
    fun sameBoundSubscriptionDoesNotSwitch() {
        // 双方都已绑定同一订阅 → 不切(重复接收同卡消息的稳态)。
        assertFalse(
            SelfIdAutoSwitch.shouldSwitch(
                incoming = true,
                messageSelfPresent = true,
                conversationSelfPresent = true,
                messageSelfSlotActive = true,
                messageSelfSubId = 2,
                conversationSelfEffectiveSubId = 2,
            ),
        )
    }

    @Test
    fun defaultSubIdIsLegacyContractValue() {
        // 旧 ParticipantData.DEFAULT_SELF_SUB_ID = -1(ParticipantData.java:51)。
        assertEquals(-1, SelfIdAutoSwitch.DEFAULT_SELF_SUB_ID)
    }
}
