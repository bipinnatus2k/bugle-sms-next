# S2 票面:U3 选人 chips / 新建会话流 Compose 化(2026-10-02)

## 范围
`ConversationActivity` 空 conversationId 分支(新会话)从 legacy 选人 Fragment 状态机翻转为 Compose 选人屏;chips 为自写实现(InputChip/FilterChip),**不使用 vendor libchips**(依赖仍保留至 S7 删 :legacy,因 legacy 类未删)。

## 新面
- `:feature:contactpicker` 模块:`ContactPickerScreen`(标题栏 + chips 行 + 搜索/号码输入框 + 常联系人/全部联系人分区列表 + "开始聊天"确认按钮)+ `ContactPickerViewModel`(chips 状态/查询/事件流);字符串自有(values + zh-rCN)。
- 域:`ContactRepository`(frequentContacts/allContacts/searchContacts/isPossibleDestination/recipientLimit;锚点 ContactUtil.java:221-236/333-340、ContactPickerData.java:188-192)+ `ConversationRepository.getOrCreateConversation`(锚点 GetOrCreateConversationAction.java:95-121)。
- 数据:`ContactsContractContactRepository`(:core:data,公共 API 直查;strequent 保序 + lookup key 并号码 = FrequentContactsCursorBuilder 核心语义;无权限 → 空列表)。:core:data 新增 libphonenumber 依赖(号码可能性判定)。`MmsConfigStore.recipientLimit`(锚点 MmsConfig.java:212)。
- :app 桥:`LegacyConversationOperationsImpl.getOrCreateConversation` = suspendCancellableCoroutine 桥接旧 `GetOrCreateConversationAction.getOrCreateConversation(participants, null, listener)`(参与者组装照第二重载 :69-80;null 会话 id / onFailed → 异常)。`ConversationAccess.bindNewConversationScreen`:会话建好后**就地重设 ComposeView 内容**为 ConversationScreen(同 document-task,不新开 task;会话 VM 在回调中构造,避开 K2 限制)。

## src/ 豁免申报(U1 先例)
- `ConversationActivity.java`:空会话分支 onCreate 换 pickerView 绑定;`updateUiState(false)` 调用注释保留(UiState 状态机进入休眠,仅 mUiState 快照保存仍在用)。

## 与旧流的刻意差异(工单申报)
1. 旧码**首个**收件人选中即后台建会话(hybrid 态再加人);本屏改为确认时一次建完——终态等价,少一次中间建会话。
2. 旧 hybrid 态可预输正文再进会话;本屏确认后直接进会话屏输入(正文预填不迁移)。
3. 搜索仅 DEFAULT directory(旧 filterPhones 双 directory 合并);ENTERPRISE 目录支持留待反馈。

## 测试
- `:feature:contactpicker` 11 条(VM 9:装载/去重/上限/原始号码校验/搜索时序/创建/失败重试/移除;冒烟 2:分区渲染 + 选人创建回调)。
- `:core:data` 委托测试 +1(getOrCreate 透传)。
- 既有 fake ×5 补接口新成员。
- 全仓 `gradlew test` 全绿(8m31s;SendQueueEngineTest 一次并发抖动,隔离重跑通过)。APK 34.8MB。

## 遗留
- chips 头像/联系人照片未渲染(文本 chip;头像管线归 UI 打磨票)。
- People & Options 的"添加更多参与者"流(旧 PICK_MORE/MAX 模式)未迁移——归 S3+ 的 PeopleAndOptions 翻转。

## S2.1 补齐:联系人头像(2026-10-02,真机反馈"联系人不显示头像")
- `:core:designsystem` 新增 `ContactAvatar(name, photoUri)`:Coil 3(SubcomposeAsyncImage)圆形加载本地 content:// 缩略图;无图/加载中/失败一律回退首字母圆底(旧 AvatarView 兜底语义)。
- 接线三处:选人列表行(40dp)、选人 chips leadingIcon(18dp,RecipientChip 增 photoUri 透传)、**会话列表行**(44dp,数据用的就是模型里早已有但从未渲染的 `ConversationListItem.icon`,旧 mIcon bind :80)。
- 依赖:coil3 3.1.0 锁版(3.2+ 拉入 Kotlin 2.4 stdlib,超出本仓 Gradle 8.13/Kotlin 2.1.21 天花板);conversationlist 补 :core:designsystem 依赖。
- 验证:全仓 test 全绿;APK 38.1MB(debug 未混淆,Coil +3.4MB,R8 后回落)。
