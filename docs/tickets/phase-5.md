# Phase 5 票务图 — UI 绞杀(Compose + Nav3,逐屏翻转)

Spec:ADR-0004(多 Activity + Nav3 混合;Activity 清单/目的地清单)、`:core:designsystem`(BugleTheme)、`:core:data`(仓库/引擎接缝)。UX 允许 M3 重设计(非像素复刻);**行为等价**仍以 legacy 为锚(委托缝零漂移)。

**翻转模式(全阶段统一,首票 U1 确立)**:
1. 新 UI = `:feature:*` 模块(apply messaging.android.library + messaging.compose + messaging.hilt);Activity 壳保留在 :app/legacy 侧,内容 Compose 化或导航翻转;
2. Nav3::app 内 `NavDisplay` + 类型化 NavKey;feature 模块提供 entryProvider 聚合(U1 建立模式);
3. **数据接缝零漂移**:读路径走 Room Flow(X3 仓库,按需扩展);写路径(SendUseCase/MarkAsRead/Draft/Archive/Delete 等)**先委托 legacy Action/事务方法**(ReceiveSmsUseCase/LegacySmsReceiveOperations 同款适配器模式),Phase 7 收尾时统一换实现;
4. 通知/小部件仍 legacy(Phase 6);设置写路径委托 legacy BuglePrefs(DataStore 迁移 Phase 6);
5. src/ 豁免:仅允许翻转 Activity 装载内容处(`setContentView`/fragment 装载改为 ComposeView/导航调用)与导航注册,逐票申报;Action/数据层 src/ 零改动。

## 任务图

```
U1 模式确立:仓库扩展 + Nav3 脚手架 + :feature:conversationlist(列表翻转)─┬─ U2 :feature:conversation(会话页+发送+子页目的地)─┬─ U5 设置/归档/拉黑 ─┬─ V 全绿+两轴评审+回写
                                                                        ├─ U3 :feature:contacts(选人/补全)──────────────────┘                    │
                                                                        └─ U4 :feature:mediapicker(附件选择)────────────────────────────────────┘
U6 入口杂项翻转(Share/Class0/RemoteInput/WidgetPick/PermissionCheck)(等 U2-U5)
```

| 票 | 内容 | 验收 |
|---|---|---|
| U1 | 领域/数据扩展(ConversationRepository 补齐列表操作:archive/unarchive/delete/multi-delete/markAsRead/setVisible 等,委托 legacy);:feature:conversationlist(Compose 列表:M3 卡片、未读徽标、草稿预览、归档页 Nav3 目的地、滑动手势可后置);ConversationListActivity 内容翻转;Nav3 模式确立(NavDisplay+Key+entryProvider 聚合) | 列表功能对照测试(repository 层)+ Compose UI 测试冒烟;全仓绿 |
| U2 | :feature:conversation:消息流(Paging 3 或全量 Flow,按 X3 现状)、ComposeMessageView Compose 化(文本/字数/SIM 选择器/附件预览)、发送 → SendUseCase(委托 legacy Insert 链)、进入会话自动已读;ConversationActivity 翻转(含状态机替代:纯浏览/选人两态);LaunchConversationActivity 深链落新页;子页 Nav3 目的地(名片详情/图片查看器/附件选择器壳) | 会话页 Compose 测试;发送链路集成测试(委托缝);全仓绿 |
| U3 | :feature:contacts:收件人补全(ContactsProvider 查询+防抖)、常联系人、选人 → GetOrCreateConversation 委托 legacy;嵌入 U2 的选人态 | 补全/选人测试;全仓绿 |
| U4 | :feature:mediapicker:相册/文档/音频选择 + 系统相机意图拍照;选中 → 草稿附件(委托 legacy Draft 链);U2 附件预览消费 | 选择器测试(解析/授权分支);全仓绿 |
| U5 | :feature:settings:应用设置+按订阅设置(写委托 legacy BuglePrefs;**含 MMS 传输模式开关接 Z1 TransportModeStore**);归档列表/拉黑列表 Nav3 目的地 | 设置读写测试;全仓绿 |
| U6 | 入口翻转:ShareIntentActivity(分享进新会话页)、ClassZeroActivity(Compose 模态,保留 singleTask/noHistory 语义)、RemoteInputEntrypointActivity、WidgetPickConversationActivity、PermissionCheckActivity | 各入口冒烟;全仓绿 |
| V | 全绿 + 两轴评审 + 修复 + 回写 + 真机清单更新 | 全绿 |

## 实施回写(2026-10-25 审计补记)

U1/U2 当时完成;U3-U6 当时延后,现已由后续票全部兑现,逐条对账:

- **U1**:ef50d505(Nav3 脚手架 + :feature:conversationlist 列表翻转 + 委托缝模式确立)。
- **U2**:fd1a745e(:feature:conversation 会话页翻转 + 发送走引擎委托缝)。
- **U3**:由 S2 兑现为 **:feature:contactpicker**(ffcbea7b:自写 chips、常联/全部/搜索、
  GetOrCreateConversation 委托桥)——模块名与票面「:feature:contacts」不一致,以实际为准。
- **U4**:由 u4-mediapicker 票兑现(5d1c91d2 起 :feature:mediapicker 面板+图库,
  相机/录音/文档随该票后续提交,详见其完成回写)。
- **U5**:由 S1 兑现(dfeaf6dd:设置三屏 Compose 翻转,**含票面挂起的 MMS 传输模式
  手动开关 UI**;写路径 legacy BuglePrefs 键零漂移)。
- **U6**:由 S3b 兑现(ShareIntentActivity = ComposeView setContentView 宿主、
  ClassZeroActivity = setContent 模态,均翻转完成,见该票交付面)。
