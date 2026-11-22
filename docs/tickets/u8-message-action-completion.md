# u8 — 消息动作补全:浮层动作补回 + 多选批量复制/转发 + 转发断腿修复

**状态:已实现(2026-11-22)。** 用户裁定驱动(浮层动作集扩为五条 + 多选批量生效 +
断腿纳入),推翻规格 ③ D10 / §13.2 R-1 / §0 三处(翻案登记见
`docs/spec/03-bubble-action-overlay-and-gestures.md` §17)。

## 范围

1. **浮层动作补回**(长按气泡):动作集从「多选 + 复制文字」扩为
   **多选 / 复制文字 / 转发 / 查看详情 / 删除**五条,顺序即此。转发与复制沿用
   顶栏同源门控(`canForwardMessage` / `canCopyToClipboard`),详情与删除常驻,
   删除为 `destructive` 观感。浮层删除/详情/转发落回屏级既有状态
   (`deleteCandidates` / `detailsMessage` / `onForwardMessages`),与顶栏同源。
2. **多选批量生效**(选择顶栏,旧版无的新能力):
   - 复制 = 任一可复制即显示,按时间正序拼接全部选中文本(无文本条目跳过);
   - 转发 = 整批均可转发即显示,合并为**一份**草稿(文本换行拼接 + 附件 flatMap)
     走转发选人流程——不静默丢弃不可转发条目,两条门控不对称即此根源;
   - 分享 / 查看详情 / 重发 / 下载保持旧版单条门控一字不改。
   - 屏回调泛化:`onForwardMessage: (Message) -> Unit` →
     `onForwardMessages: (List<Message>) -> Unit`(浮层单条 = 单元素列表)。
3. **转发断腿修复**:探索发现 `UIIntentsImpl.getConversationActivityIntent` 把
   `DraftMessage` 放进 ConversationActivity 的 `UI_INTENT_EXTRA_DRAFT_DATA` extra,
   但该壳从不消费——转发选完目标会话 composer 恒空白(s7a5 交付时就断,"intent
   实发 = 真机复核"条款拦住了它,无人实发过)。修复链:
   - ConversationActivity 读回 extra(IntentCompat 形照 ForwardMessageActivity),
     既有会话 / 新建会话两个装载分支都下传;
   - 绑定层投影为域种子 `ConversationDraftSeed`(:feature:conversation;:app 的
     `DraftMessage` 因 @Parcelize 不可下沉)经 assisted factory 注入 VM,
     组合内 `hiltViewModel` 保持内联进目标组合参数(compose-rules
     ViewModelInjection 约定);
   - VM init 播种:顶替 composer 全量 + `userEdited` 挡 DB 草稿流覆盖;VM fresh
     实例播一次(配置变更 VM 存活不重播;进程死亡 / CLEAR_TOP 重建由 intent 重读
     + 会话页离开时的 DB 草稿腿兜底);
   - 「分享进会话」(`launchConversationActivityWithParentStack` 的 sms_body 路径,
     同 extra)顺带复活。

## 改动面

- `feature/conversation/.../ConversationScreen.kt`:浮层五动作
  (`MessageBubbleRow` + 回调穿线)、顶栏批量门控与批量装配
  (`MessageSelectionTopBar` 收 `selected: List<Message>`,内部 `singleOrNull`
  派生单条门控)、`onForwardMessages` 签名。
- `feature/conversation/.../ConversationViewModel.kt`:`@Assisted("initialSeed")`
  种子参数(默认 null,测试零改)+ init 播种;`ConversationDraftSeed` 域类型同文件。
- `app/.../ui/ConversationIntents.kt`:`startForward(activity, messages: List<Message>)`
  + `mergedForwardDraft(messages)`(单条语义与旧版逐字节一致:非空文本直传、
  空归一 null)。
- `app/.../ui/ConversationActivity.kt`:读 draft_data extra,两分支下传。
- `app/.../ui/ConversationScreenBindings.kt`:两 bind 签名增 `initialDraft`,
  载体 → 域种子投影。

## 测试

- `ConversationBubbleGestureTest` +4:浮层转发回调捕获(单元素列表)/ 失败出向无
  转发项 / 浮层删除 → 确认框 → 入队 / 浮层详情 → 详情框;FakeRepos 补
  `deletedMessages` 记录面。
- `ConversationScreenSmokeTest`:多选用例改写为批量语义(剪贴板拼接
  `"first\nsecond"` 时间正序、溢出 Forward 在、share/details 仍单条限定)+
  混选新用例(失败出向混入 → Forward 隐、Copy 在);`message()` 助手增时间锚参数。
- `ConversationViewModelTest` +3:`initialSeed` 播种 + DB 草稿流不覆盖 /
  种子随 send 入 OutgoingMessage / persistDraft 落种子内容。
- `:app MergedForwardDraftTest` 新 5 测:单条直传 / 空归一 null / 批量拼接跳空 /
  附件 flatMap 同序 / 全无文本 text=null。
- 交付读数:`:feature:conversation` 80 测、`:app` 全绿,两模块 detekt 零报。

## 偏差申报与登记

- **批量复制/转发超出旧版行为**(旧 ActionMode 门控 = 恰好一条),用户裁定的新
  能力,无 legacy 锚;转发合并语义(拼接 + flatMap)为本侧定义。
- **"Fwd: " 前缀偏差维持**(s7a5 原申报):MMS 主题列本侧未建模,`mergedForwardDraft`
  不加前缀。
- **种子顶替既有 DB 草稿**为预期语义(转发内容 = composer 全量);种子不含文本时
  composer 文本清空、仅附件入位。
- **真机复核项**(沿 s7a5"intent 实发不测"惯例):浮层/顶栏转发端到端(选人 →
  目标会话 composer 预填文本+附件 → 可发)、批量复制/转发、分享进会话预填、
  外部 provider 附件经 ClipData 授权的转发。
