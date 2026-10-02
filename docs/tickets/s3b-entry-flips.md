# S3b 票面:入口批量翻转——转发/分享/WidgetPick/Class0/VCard(2026-10-02)

## 共用选会话屏
`:feature:conversationlist` 新增 `ConversationPickerScreen` + `ConversationPickerViewModel`
(ACTIVE 会话轻量投影,`timestamp > 0` 过滤空会话;`allowNewConversation` 对应旧
`HIDE_NEW_CONVERSATION_BUTTON_KEY`);:app `ConversationPickerAccess` 提供
forward/share/widgetPick 三个绑定(EntryPoint 取仓库,VM 组合外构造)。

## 逐入口
| 入口 | 翻转方式 | 语义锚点 |
|---|---|---|
| ForwardMessageActivity | onCreate 换 ComposeView 选会话屏 | 选中/新建 → `UIIntents.launchConversationActivity/CreateNewConversationActivity` 携 draft extra(零漂移,draft 原样透传) |
| ShareIntentActivity | 保留 SENDTO 早退分支;`onAttachFragment` 的 draft 构建体**原样搬迁**为 `buildDraftFromIntent()` onCreate 直调;选择面换 Compose | 文本/多 uri/媒体类型推断(file:// 丢弃、MediaMetadataRetriever 类型提取)全部 legacy 原码 |
| WidgetPickConversationActivity | onCreate 换 ComposeView(allowNew=false) | 选中 → `saveConversationidPref` + `WidgetConversationProvider.rebuildWidget` + RESULT_OK(bridge 直调 legacy 包内静态) |
| ClassZeroActivity | **重写**:plain Activity → AppCompatActivity(ComposeView 需 view-tree lifecycle);AlertDialog → 状态驱动 Compose 对话;队列/计时器(5min)/保存(`ReceiveSmsMessageAction`)逻辑原样 | queueMsgFromIntent/processNextMessage/saveMessage/onStart-onStop 计时恢复逐行保留 |
| VCardDetailActivity | 换 ComposeView `VCardDetailScreen`(:app,ez-vcard 0.12.1) | 解析电话(tel URI number)/邮件/组织/备注 + 结构化姓名;**刻意差异:暂无"添加到联系人"按钮**(旧 Fragment 附加动作,待后续票) |
| RemoteInputEntrypointActivity | **不翻转**(纯逻辑跳转,无 UI) | 归 S4 通知栈迁移一并处理 |

## src/ 豁免申报(U1 先例)
上述五个 Activity 的 onCreate/接口清理(ShareIntentFragment.HostInterface/FragmentOnAttachListener 移除,静态工具全保留)。ClassZero 为整体重写,逻辑逐行保留有注释锚。

## 工程坑(记忆同步)
- Java 里不能静态直引 Kotlin 顶层函数(`mutableStateOf`)→ 桥提供 `newClassZeroDialogMessageState()` helper;
- Kotlin `Function0<Unit>` 与 Java void lambda/方法引用不兼容 → 桥参数用 `Runnable`;
- ez-vcard 0.12 API:Telephone 是 URI 属性(`phone.uri?.number`),Email/Note 取 `.value`(非 `.text`);
- :app 此前只有 ui/foundation,本票补 material3 + icons-extended(app 内 Compose 屏需要)。

## 测试
选会话屏冒烟 ×2(行渲染+选择回调、新会话入口开关);全仓 `gradlew test` 全绿;APK 见下。
