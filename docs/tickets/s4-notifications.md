# S4 票面:通知栈 Kotlin 收口重写(2026-10-02)

## 架构:收口点(choke point)而非逐点替换
新 Kotlin 实现 `MessagingNotifierImpl` 成为**唯一**通知来源;legacy `BugleNotifications.update(silent, conversationId, coverage)` 开头挂静态转发钩子(`setModernNotifier`,BugleApplication 引导线程经 `NotifierAccess` EntryPoint 注册)。**所有**现有调用方零改动自动切换:
- 现代 Kotlin 侧:SMS 接收(LegacySmsReceiveModule:118)、MMS 接收/下载/失败(LegacyMmsOperationsImpl ×3)、引擎发送失败(LegacySendFailureNotifier);
- legacy Java 侧(仍活跃):MarkAsReadAction / MarkAsSeenAction / ConversationData.setFocus / NoConfirmationSmsSendService(快捷回复后) / DeleteConversationAction / RedownloadMmsAction / UpdateMessageNotificationAction / BootAndPackageReplacedReceiver。
未注入钩子(测试)时走 legacy 原路径,行为不变。

## 新面
- 域:`MessagingNotifier`(updateMessages/updateErrors/refreshAfterMarkRead/refreshAfterMarkAllSeen;锚点 KDoc)。
- DAO:`NotificationDao`(:core:data)——未读 = status∈{100,101} AND seen=0 新→旧(getNotificationQuerySql WHERE,ConversationMessageData.java:629-639);失败 = status∈{8,106} 旧序(NotificationState.java:50-58);文本聚合沿用消息流的引号编码(group_concat,URI 不聚合故安全)。
- 实现(:app):渠道沿旧 id `messaging_channel`(HIGH);单会话 MessagingStyle(最近 8 条,旧 MAX 同量级)+ 多会话汇总(group summary);快捷回复 = 旧 `UIIntents.getPendingIntentForSendingMessageToConversation`(RemoteInputEntrypointActivity,extras 零漂移);聚焦会话抑制(旧 `DataModel.isFocusedConversation`);手动下载消息显示"点按下载";失败通知旧 tag `:error:` + 旧声音 R.raw.message_failure + 发送/下载分开计数的旧文案复数。
- Java 桥:`LegacyNotifierBridge`(GlobalScope fire-and-forget,legacy post 本就异步)+ `NotifierAccess` 引导。

## src/ 豁免申报
- `BugleNotifications.java`:update(3参) 加钩子(legacy 体内核保留休眠,未注入可回退);
- `BugleApplication.java`:引导线程注册 notifier(紧邻 setWriteListener,同款纪律);
- `MessageStreamMapper.kt`(core/data):`concatenatedPartsToText` private→公开(:app 复用)。

## 刻意差异(工单申报)
- Wear 分束页不迁移(范围剪裁,grill 锁定);
- 渠道参数 HIGH + 声音/振动交系统渠道管理(旧 per-pref 铃声细粒度未迁移;send_sound 出站提示音不受影响);
- 汇总通知 id/tag 为新常量(旧经 prefs 跟踪 group children;全量重建时 cancelAll 重发,语义等价);
- 摘要正文用 notification_new_messages 复数;错误删除动作(deleteIntent)未接。

## 测试
- `notificationQueries_matchLegacyWhereSemantics`(:core:data,未读/已见排除/手动下载位/失败分类四重断言)。
- 全仓 `gradlew test` 全绿(9m10s,零既有断言改动);APK 33.1MB。
- 真机验收点:收 SMS/MMS 弹通知(聚焦会话不弹)、通知快捷回复、打开会话自动清除、发送失败红叉通知、多会话汇总。

## 真机崩溃修复(2026-10-02,失败通知格式化)
- **崩溃**:updateErrors 的 `getQuantityString(notification_send_failures, n, n)` 抛
  MissingFormatArgumentException——旧复数格式带**两个** `%d`(消息数, 会话数;
  MessageNotificationState.java:1183-1185 同序双参),单参传入即崩。
- **修复**:按旧序传双参(失败数, 涉及会话 distinct 数);摘要复数
  notification_new_messages 为单 `%d` 安全。
- **回归锁**:MessagingNotifierImplTest ×4(:app,独立 Room 库直跑真资源格式化 +
  NotificationManager 断言——此类"资源格式参数不匹配"只有真跑才能暴露)。
- 顺带加固:聚焦读取与快捷回复动作在 Factory 未就绪环境(独立测试)降级跳过。

## 真机反馈二:进入应用弹出 128 天前的旧失败通知(2026-10-02,已修)
- **与上次崩溃同根**:telephony 历史里一条陈年失败短信被首启 Sync 同步为 status=8;上次崩溃 = "弹这条通知"时格式化缺参;修复后通知弹出,暴露下一条问题。
- **根因(重写丢失 legacy 守卫)**:旧失败通知对**可观察会话**跳过(MessageNotificationState.java:1123 `isNewMessageObservable` = 列表停在最新 OR 会话聚焦——列表页/会话页内已有红色失败标注,不重复系统通知)。重写漏掉 → 进应用即弹陈年通知。
- **修复**:updateErrors 过滤可观察会话(dataModelOrNull 降级);顺带补齐旧单会话失败通知的 parity——正文 = 失败消息摘要,点击直达(:1148-1151 的 destinationIntent 语义;目标暂为列表入口,直达会话页待 UIIntents 现代化)。
- 用户的处置:该陈年失败消息可长按删除/重发;删除后失败通知自动清空(空集 cancel)。

## 真机反馈三:失败通知点击目标与信息量(2026-10-02,已升级)
- 用户诉求:点击直达对应会话 + 更详细信息(此前:正文只有摘要、点击去列表)。
- 单会话失败:标题 = 类型(信息未发送/未下载,line1_singular);正文 = `[会话名] 失败摘要`;
  点击 → ConversationActivity 直达该会话(旧 destinationIntent 语义补全)。
- 多会话失败:InboxStyle 逐会话行 `[会话名 ×条数] 摘要`(最多 5 行);点击回列表。
- 测试:multi-failure InboxStyle 构建用例;单失败标题/正文格式化随现有用例覆盖。

## 真机反馈四:每次点进会话都弹失败通知(2026-10-02,根因=守卫缺一条腿,已对齐)
- **对齐验证结论**:触发链与 legacy 完全一致——进入会话 → markConversationRead →
  MarkAsReadAction → `update(false, UPDATE_ALL)`(MarkAsReadAction.java:91,含失败检查)。
  legacy 不弹的原因在**守卫**:`isNewMessageObservable = 列表停在最新 OR 会话聚焦`;
  "列表停在最新"由旧列表持续维护(ConversationListData.java:200-209),且置 true 时
  顺带 handleMessagesSeen(:181-185 → markAllMessagesAsSeen + 取消副用户通知)。
  Compose 列表从未设置该标志(DataModel 字段默认 false)→ 守卫只剩"聚焦会话"一条腿
  → 进入任意**其他**会话时,陈年失败会话不在聚焦内 → 弹通知。
- **修复**(全链对齐):
  1. ConversationListScreen 跟踪 LazyListState(DESC 列表 index 0 = 最新),
     `onScrolledToNewestChanged` 出参;
  2. conversationListEntries 透传;AppNavHost 接线 →
     `DataModel.setConversationListScrolledToNewestConversation` + 置 true 时
     `BugleNotifications.markAllMessagesAsSeen`(旧 handleMessagesSeen 语义);
  3. 连带修复(同标志的下游):列表可见时收信自动 seen(接收路径的
     inObservableConversation 分支自此生效)、列表在场不再积累未读通知。
- 全仓 test 全绿;APK 33.5MB。

## 真机反馈五:守卫仍被绕过 + 陈年失败重复打扰(2026-10-02)
- **用户裁定新增机制(工单申报,legacy 无)**:失败系统通知加**年龄上限 3 天**
  (`FAILURE_NOTIFY_MAX_AGE_MS`)——陈年失败只在应用内红色标注呈现,不再弹系统通知。
  legacy 的隐性抑制 = 可观察守卫(正常态列表在顶,恒抑制);显式年龄上限是更直白的
  等价物。该条 128 天的失败消息自此彻底安静。
- **守卫仍被绕过的观察仍在**:静态核查触发链(MarkAsRead UPDATE_ALL)与守卫输入
  (flag 单一写入方)未见破绽;已在 D1 调试页加**通知诊断**:
  - 环境区新增"列表停在最新: true/false"实时值(复现时直接读出守卫腿状态);
  - 通知面新增"手动触发失败通知检查"按钮(当场验证守卫/年龄过滤行为)。
  下次复现:先看调试页 flag 值 → 若 false 则 flag 维护断链(继续查列表回调时序);
  若 true 仍弹则守卫代码路径另有问题。

### 回写更正(2026-10-25 审计,账实同步)
- **上节"该条 128 天的失败消息自此彻底安静"已不成立,更正为:已上线后因 ISSUE-001
  排障被手动禁用,当前不生效**——2026-10-04 起 e9164148 注释、f2c06903 处置登记
  (自用排障需看到任意年龄的失败通知,属刻意决定;open-issues.md ISSUE-001 已登记
  此口径)。年龄过滤两行(`ageCutoff = …` + `rows = rows.filter { … }`)以注释体
  保留在 :app 的 MessagingNotifierImpl,常量 `FAILURE_NOTIFY_MAX_AGE_MS` 仍在;
  当前陈年失败通知照常弹出,恢复指引见 open-issues.md ISSUE-001 与代码内注释。
  禁用位置在 :app 通知实现;core/data 侧 `NOTIFICATION_MAX_AGE_MS`(未读通知行
  cutoff)是另一条线,未受影响。
- **票面其余"未读 = status∈{100,101} AND seen=0"语义(见"新面"一节旧口径)已由
  S11/T11.5 改写**:通知存活锚改 read + 3 天 cutoff——NotificationDao 未读查询现为
  `WHERE message_status IN (100,101) AND read = 0 AND received_timestamp >= :cutoffMillis`
  (调用方传 now − NOTIFICATION_MAX_AGE_MS;"进会话或手动已读才清,列表进入不清";
  seen 降为提醒门输入)。
