package dev.bipinnatus.messaging.core.domain

/**
 * 会话 self id 的 auto-switch 决策(S6/C4 下沉的纯函数;语义权威 =
 * `BugleDatabaseOperations.addSelfIdAutoSwitchInfoToContentValues`,
 * src/com/android/messaging/datamodel/BugleDatabaseOperations.java:603-645,下称 旧:603-645)。
 *
 * 这是该语义**最后一次建模机会窗口**(票面 C4):sync 链(C2 移植)与接收链(C4 自持)
 * 共用本函数单一事实源,行号锚点集中在此,后续任何偏离都在这里显式登记。
 *
 * ## 六分支(与 旧:606-644 逐一对应)
 *
 * 1. 非入向消息(:606-608,`!message.getIsIncoming()`,即 message_status < 100)→ 不切;
 * 2. 消息 self 或会话 self 任一缺席(:610-615,null self id)→ 不切;
 * 3. 消息 self 订阅已不活跃(:629-632,`!messageSelf.isActiveSubscription()`,slot 基)→ 不切;
 * 4. 消息 self 未绑定订阅(:633-636,subId == DEFAULT_SELF_SUB_ID = -1,pre-MSIM 消息)→ 不切;
 * 5. 会话**有效**订阅(:638-639,`getEffectiveSubId(conversationSelf.getSubId())`:未绑定 →
 *    系统默认 SMS 订阅;已绑定 → 原值)与消息订阅不同(:641-643)→ **切换**;
 * 6. 有效订阅相同(:644)→ 不切。
 *
 * 纯判定,**不含**落列前的目标 self 有效性校验(旧 addConversationSelfIdToContentValues
 * :652-668,"目标 self slot != -1 才落 current_self_id")——那是写侧守卫,留在编排器;
 * 也不含会话行的实际更新。输入全部为已读出的行级事实,输出只有"是否切换"。
 *
 * 契约值按 QueueDao 先例以字面量承载(telephony/ParticipantData 的跨应用契约,不收编为状态)。
 */
object SelfIdAutoSwitch {

    /** 旧 `ParticipantData.DEFAULT_SELF_SUB_ID`(ParticipantData.java:51,-1;未绑定订阅)。 */
    const val DEFAULT_SELF_SUB_ID: Int = -1

    /**
     * 判定是否把会话 self 切到消息 self。
     *
     * @param incoming                     消息是否入向(message_status >= 100,
     *                                     MessageData.getIsIncoming :650-652)。
     * @param messageSelfPresent           消息 self 参与者 id 已解析(非 null)。
     * @param conversationSelfPresent      会话 self 参与者 id 已解析(非 null)。
     * @param messageSelfSlotActive        消息 self 行的订阅活跃(sim_slot_id != -1,slot 基
     *                                     语义与 [SelfIdAutoSwitch] 锚文 :629-632 一致)。
     * @param messageSelfSubId             消息 self 行的 sub_id(原始值)。
     * @param conversationSelfEffectiveSubId 会话 self 的**有效**订阅 id(调用方按
     *                                     getEffectiveSubId 语义解析:DEFAULT(-1) → 系统默认
     *                                     SMS 订阅,系统负值归 -1,否则原值;PhoneUtils.java:
     *                                     193-198)。
     * @return true = 把会话 current_self_id 切到消息 self(是否真能落列仍由写侧守卫裁定)。
     */
    fun shouldSwitch(
        incoming: Boolean,
        messageSelfPresent: Boolean,
        conversationSelfPresent: Boolean,
        messageSelfSlotActive: Boolean,
        messageSelfSubId: Int,
        conversationSelfEffectiveSubId: Int,
    ): Boolean {
        // Only auto switch conversation self for incoming messages.(旧 :606-608)
        if (!incoming) return false
        if (!messageSelfPresent || !conversationSelfPresent) return false // 旧 :610-615
        if (!messageSelfSlotActive) return false // 旧 :629-632
        if (messageSelfSubId == DEFAULT_SELF_SUB_ID) return false // 旧 :633-636
        // 旧 :638-643:会话有效订阅 != 消息订阅 → 切。
        return conversationSelfEffectiveSubId != messageSelfSubId
    }
}
