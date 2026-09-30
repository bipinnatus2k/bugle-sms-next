# Phase 1 票务图 — 领域骨架 + 特征测试

Spec:路线图 Phase 1;ADR-0002(引擎语义)、ADR-0003(双写语义)为被锁定行为的权威描述。
铁律:**src/** 零改动**。特征测试(test source set)只观察;任何"不改旧源码就测不了"的阻塞点必须停下报告,由人决策。测试位于 `:app` 的 `src/test/`(Robolectric 单元测试,跑 `./gradlew :app:testDebugUnitTest`)。
环境同前(JAVA_HOME/ANDROID_HOME/GRADLE_USER_HOME;提交 `-c commit.gpgsign=false`)。Robolectric 首跑会从 Maven Central 拉 android-all jar,网络可达。

## 锁定对象(被测行为的验收基准)

| 链路 | 关键语义(来自 ADR/架构分析) |
|---|---|
| 发送 SMS | InsertNewMessageAction 双写时序(telephony 先/bugle 后、事务边界);状态 YET_TO_SEND→SENDING→SENT/FAILED;多段拆分按运营商配置;快失败(无网络/飞行模式)路径 |
| 接收 SMS | ReceiveSmsMessageAction:telephony 收件箱插入 + bugle 入库 + 会话元数据更新(含 auto-switch selfId)+ 通知触发;CLASS_0 分支不落库 |
| 待处理队列 | ProcessPendingMessagesAction:按 selfId 串行、重试窗口与退避、超窗转 FAILED/AWAITING_RETRY |
| Sync | SyncManager:批量窗口、脏窗口重扫(isBatchDirty)、全量节流、同刻单飞 |

## 任务图

```
W1a 测试基建(TestFactory/DB/影子服务,冒烟通过) ──┬─ W1b 发送链特征测试
                                                  ├─ W1c 接收链特征测试
                                                  └─ W1d 队列+Sync 特征测试
W2 domain 骨架(实体+17态状态机+映射,纯 JUnit)  ←—— 与 W1 线并行,无依赖
全部合并 ─→ V 全仓构建+全部测试绿 + 两轴评审 + 修复 + 回写
```

| 票 | 内容 | 验收 |
|---|---|---|
| W1a | `:app` 测试基建:TestFactory(实现 Factory 抽象,同步 stub ActionService 直接 executeAction/doBackgroundWork)、bugle_db 引导(DatabaseHelper 临时库)、Robolectric @Config(sdk 取其支持且 ≤34)、ShadowSmsManager/ShadowSubscriptionManager/ShadowAlarmManager 接线;一条冒烟测试证明 Action 全链路可跑 | 冒烟测试绿;`testDebugUnitTest` 退出码 0;基建全部在 test 源集,src 零改动 |
| W1b | 发送链特征测试(W1a 之上):上表"发送 SMS"行逐条断言现状 | 断言数 ≥6;全部绿 |
| W1c | 接收链特征测试:上表"接收 SMS"行 | 断言数 ≥5;全部绿 |
| W1d | 队列+Sync:上表两行(重试窗口用可注入时钟/直接构造状态行) | 断言数 ≥6;全部绿 |
| W2 | `:core:domain` 实体(Message/Conversation/Participant/Part)+ `MessageState` 17 态枚举(与 MessageData.BUGLE_STATUS_* 1:1)+ 双向映射 + isFailed/isPending 等扩展属性;`DomainModuleMarker` 删除;纯 JUnit 测试(不依赖 W1) | 映射穷尽测试(17 态双向)绿;零 Android 依赖复核 |
| V | 合并、全仓 assembleDebug + 全部单测绿、两轴评审、修复、票面回写 | 全绿 |

## 实施回写(2026-09-30,票实一致化)

五票全部实施并合并;合并分支 `modern/phase-1` 上 `assembleDebug` + `:app:testDebugUnitTest`(37)+ `:core:domain:test`(26)全绿。累计特征测试 **37 条 / 约 300 断言**,全部标注旧码方法+行号。

### 行为发现清单(Phase 2/3 的裁决输入)

1. **队列黑洞(结构性缺陷)**:participants.sim_slot_id 默认 INVALID,isActiveSubscription 只看 slot——无 slot 的 self 的全部待发消息被静默转 FAILED(ProcessPendingMessagesAction:337-355)。**Phase 3 引擎重写时按已修正项处理 = 行为增强**,记 ADR-0002。
2. **auto-switch 隐式耦合**:切换成立依赖 ParticipantRefresh 在 insert 瞬间用 SubscriptionInfo 回填 slot;且旧码忽略切换布尔返回值,`conversation_self_id_change` 广播无条件播发(W1c)。
3. **重试窗口基准是 retry_start_timestamp**:建表默认 0 的行立即过期转 FAILED(W1d)。
4. **Fixup 崩溃恢复无 AWAITING_RETRY 路径**,直转终态 FAILED 且零通知(W1d)。
5. **executeAction 返回值语义不统一**:SMS 返回未改动 draft(库行是内部副本),MMS/广播返回已改写对象;"未发送即 SENT"的 telephony 错标(旧码 TODO 自认)(W1b)。
6. 静态参与者缓存跨测试泄漏(W1b/W1c/W1d 三票独立撞见)。

### 评审处置

- 双轴通过:五票验收全达标、`git diff -- src/` 为空、24 文件全部可归因、无永真断言。
- **修复落地**:缓存复位归拢进 CharacterizationTestRule(三处拷贝已漂移——W1d 漏号码缓存,实证归拢价值);删除 Rule 死方法 getWritableDatabase;弱断言改 assertTrue。既有测试类内的三处复位保留(双保险,不动已验证测试)。
- **登记不动**:Parcel 构造 helper 两处轻微重复(特征测试求稳);`toLegacyValue()`/`legacyValue` 双途径与 `isVisible` 命名待 Phase 2 映射层时统一。
- **登记欠账**:无显式"飞行模式"场景(以无 SIM/RADIO_OFF 间接锁定);SyncMessagesAction 真实同步线程段降级为记录。
