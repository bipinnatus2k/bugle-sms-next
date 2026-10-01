# B1 票面:真机反馈二轮修复——聊天顺序颠倒 + SIM 选择器不显示(2026-10-02)

## 缺陷 1:会话页消息顺序整体颠倒
- **根因(双重翻转)**:DAO 契约输出新→旧(`received_timestamp DESC`,ConversationDao KDoc 明确"翻转归展示层");VM 又做了 `asReversed()`(旧→新);而屏幕 `LazyColumn(reverseLayout = true)` 的语义是 **index 0 停靠底部 = 最新在底**——需要 DESC 直喂。两处翻转叠加 ⇒ 最旧在底、最新在顶。
- **修复**:VM 删除 `asReversed`,DESC 直喂 reverseLayout 列表(旧码 ConversationMessageData.java:789-790 的游标翻转语义由 reverseLayout 承载)。
- **回归锁**:`messages_preserveRepositoryDescOrder_noDoubleReversal`(fake 仓库发 [new,old] → VM 输出原样);:core:data 的 `messageStream_ordersNewestFirstAndExcludesDrafts` 已锁 DAO DESC。

## 缺陷 2:SIM 选择器在双卡机上不显示
- **根因(数据源语义错)**:fbe00f64 的 DAO 按 `conversation_participants` 会话内过滤 self——但每个会话只绑**一个** self 参与者,查询恒返回 1 行,`size >= 2` 永不成立。legacy 的选择器数据源是 **PARTICIPANTS_URI + `sub_id <> -2` 的全局 self 查询**(ConversationData.java:376-381 SelfParticipantLoaderCallbacks),列出所有活动 SIM 供切换发送订阅。
- **修复**:
  - DAO 换 `observeSelfParticipantRows()`:`SELECT DISTINCT sub_id, subscription_name FROM participants WHERE sub_id >= 0`(全局,不带会话过滤);
  - 活动性过滤(旧 `isActiveSubscription`/`getSelfParticipants(true)` 语义)在仓库层经新缝 `ActiveSubscriptionsSource`(:core:data,telephony 实现 + 缺权限回退空集)完成;
  - 域契约更名 `observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>>`(SelfSubscription 含订阅显示名);chip 文案 = 订阅名(SubscriptionInfo.displayName),空回退 "SIM n"。
- **回归锁**:`selfSubscriptions_globalSelfRows_filteredByActiveSet`(:core:data,含已拔出卡/默认 self/-2 哨兵三重排除断言)+ VM 流测试 + 冒烟(名称 chip)。

## 变更面
- :core:domain ConversationRepository(+SelfSubscription,方法更名);:core:data DAO/仓库/DataModule/新 ActiveSubscriptionsSource;:feature:conversation VM+屏幕;测试 fake ×3(feature/conversation ×2、conversationlist ×1)。
- 已知边界:订阅增拔的实时性依赖下一次 DB 变更触发 Flow 重放(活动集在发射时读取);SIM 热插拔即时刷新留给后续打磨(旧码有 OnSubscriptionsChangedListener,归 S6 ParticipantRefresh 迁移时一并处理)。

## 验证
全仓 `gradlew test` 全绿(8m15s,零既有断言改动);APK 35.3MB。
