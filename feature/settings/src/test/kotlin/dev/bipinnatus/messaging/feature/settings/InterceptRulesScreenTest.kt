package dev.bipinnatus.messaging.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import dev.bipinnatus.messaging.core.domain.CustomCodeRule
import dev.bipinnatus.messaging.core.domain.CustomExemptRule
import dev.bipinnatus.messaging.core.domain.CustomSpamRule
import dev.bipinnatus.messaging.core.domain.InterceptRuleRepository
import dev.bipinnatus.messaging.core.domain.SenderRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * u14:「拦截规则」屏豁免 section 冒烟(添加卡输入 → 仓库转发;已存豁免行渲染)。
 * 替身仓库记录增删调用;一屏一测、一方法一 setContent。
 * Main 保持 Robolectric 真调度(换 StandardTestDispatcher 会冻组合时钟,行不组合)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InterceptRulesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeInterceptRepo : InterceptRuleRepository {
        val exempts = MutableStateFlow<List<CustomExemptRule>>(emptyList())
        val addedExempts = mutableListOf<Pair<String, Boolean>>()
        val removedExempts = mutableListOf<Long>()

        override fun observeCodeRules(): Flow<List<CustomCodeRule>> = flowOf(emptyList())
        override fun observeSpamRules(): Flow<List<CustomSpamRule>> = flowOf(emptyList())
        override fun observeExemptRules(): Flow<List<CustomExemptRule>> = exempts
        override fun observeSenderRules(): Flow<List<SenderRule>> = flowOf(emptyList())

        override suspend fun addCodeRule(keyword: String, candidateRegex: String, senderPattern: String?): Long = 0L
        override suspend fun removeCodeRule(id: Long) = Unit
        override suspend fun addSpamRule(pattern: String, isRegex: Boolean, weight: Int): Long = 0L
        override suspend fun removeSpamRule(id: Long) = Unit
        override suspend fun addExemptRule(pattern: String, isRegex: Boolean): Long {
            addedExempts += pattern to isRegex
            return (addedExempts.size).toLong()
        }
        override suspend fun removeExemptRule(id: Long) {
            removedExempts += id
        }
        override suspend fun setSenderRule(destination: String, allow: Boolean) = Unit
        override suspend fun removeSenderRule(destination: String) = Unit
    }

    @Test
    fun exemptSection_rendersExistingRule() {
        val repo = FakeInterceptRepo().apply {
            exempts.value = listOf(CustomExemptRule(id = 7, pattern = "还款提醒", isRegex = false))
        }
        composeRule.setContent {
            InterceptRulesScreen(
                viewModel = InterceptRulesViewModel(repo),
                title = "Intercept rules",
                onBack = {},
            )
        }
        // 豁免 section 在 LazyColumn 靠后位置:先滚到已存豁免行本身再断言(标题行在卡上方,
        // 只滚标题会让行仍在视口外——冒烟测试同型滚动对象取目标行)。
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("还款提醒"))
        composeRule.onNodeWithText("Exempt keywords (never intercept)").assertExists()
        composeRule.onNodeWithText("还款提醒").assertIsDisplayed()
    }

    @Test
    fun exemptAddCard_typedPattern_forwardsToRepository() {
        val repo = FakeInterceptRepo()
        composeRule.setContent {
            InterceptRulesScreen(
                viewModel = InterceptRulesViewModel(repo),
                title = "Intercept rules",
                onBack = {},
            )
        }
        // 直滚到豁免卡项(项序:验证码头/卡,垃圾头/卡,豁免头/卡 → 卡在 index 5;
        // hasText 滚动只保证命中行入视口,整卡组合须滚到卡项本身)。
        composeRule.onNode(hasScrollAction()).performScrollToIndex(5)
        val inputNodes = composeRule.onAllNodesWithText("Keyword or regex").fetchSemanticsNodes()
        val lastInput = inputNodes.maxByOrNull { it.boundsInRoot.top }
        composeRule.onAllNodesWithText("Keyword or regex").onLast()
            .performTextInput("工行尾号")
        // 添加钮与输入框同卡同列:取最后一个输入框正下方首个 Add(几何相邻是最稳锚;
        // onLast/索引在 LazyColumn 部分组合下不稳)。
        val addNodes = composeRule.onAllNodesWithText("Add").fetchSemanticsNodes()
        val targetIndex = addNodes.indices
            .filter { addNodes[it].boundsInRoot.top > lastInput!!.boundsInRoot.bottom }
            .minByOrNull { addNodes[it].boundsInRoot.top }
        assertEquals(
            "inputs=${inputNodes.size} adds=${addNodes.size} target=$targetIndex",
            true,
            targetIndex != null,
        )
        composeRule.onAllNodesWithText("Add")[targetIndex!!].performClick()
        composeRule.waitForIdle()
        // viewModelScope.launch 在真 Main 上异步收敛:短轮询等转发落库(上限 5s)。
        val deadline = System.currentTimeMillis() + 5_000
        while (repo.addedExempts.isEmpty() && System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            Thread.sleep(20)
        }
        assertEquals(listOf("工行尾号" to false), repo.addedExempts)
    }
}
