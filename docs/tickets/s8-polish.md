# S8 条目池:打磨项(非线性,随时插队,2026-10-03)

条目间互不依赖;标注了与主线票的天然汇合点。每条动手前先在本文件销账。

| # | 条目 | 来源 | 汇合点/备注 |
|---|---|---|---|
| 1 | widget 打磨:深色主题变体、LARGE/MEDIUM/SMALL 尺寸档、列表"更多会话"尾行+头部点击回列表、预览图 | s5-widgets.md:22-24 | 无依赖 |
| 2 | 会话列表滑动删除手势(归档) | s1-settings.md:33 | 无依赖 |
| 3 | Nav3 升 1.2 稳定线 + `lifecycle-viewmodel-navigation3` per-entry VM 作用域(修多选态残留) | ConversationListEntries.kt:38-45 登记欠账 | Nav3 已 1.2.0 stable(2026-09 核实);需同步核对 catalog 其余升版空间 |
| 4 | 通知 deleteIntent 接线(失败通知删除动作) | s4-notifications.md:21-24 四差异之一 | 无依赖 |
| 5 | VCard 详情"添加到联系人" | s3b-entry-flips.md:16 | 无依赖 |
| 6 | UIIntents 现代化收口 | s4 真机反馈二 | 与 S7b L3 自然汇合,可提前设计 |
| 7 | 企业(ENTERPRISE)联系人目录支持 | s2-contactpicker.md:18 | 按需求反馈决定做不做 |
| 8 | D1 增量:环形日志、MMS PDU 注入、时间偏移、ADB 广播驱动 | d1-debug.md:36-38 | 环形日志对 ISSUE-001 定位有用,可提前 |
| 9 | **ISSUE-001**:失败通知可观察守卫根因 | open-issues.md | 不排期:等真机复现 → D1 诊断定位树两腿排查;缓解已上线 |

设备依赖项(ISSUE-001、widget 真机项)随真机反馈插队,不等票序。

## 用户代码标注清单(2026-10-04 真机评审,TODO 直接标在源码;本票销账来源)

| # | 项 | 标注位置 | 备注/依赖 |
|---|---|---|---|
| 10 | 会话消息流 Paging 懒加载 + FastScroll | ConversationScreen.kt(消息 LazyColumn) | 与 #3 Nav3 升级同窗做;数据面 ConversationDao 已 DESC,接 Paging 3 |
| 11 | 会话列表 Paging 懒加载 | ConversationListViewModel UiState.items + ConversationListScreen | 同上 |
| 12 | 联系人列表 Paging 懒加载 + FastScroll | ContactPickerViewModel UiState + ContactList;库:github.com/oikvpqya/fastscroller-compose-multiplatform | ContactRepository 查询需分页形态 |
| 13 | 收件人输入换 ChipTextField | ContactPickerScreen(chips 区,现 ChipsRow 标注"弃用");库:github.com/dokar3/ChipTextField | 替换自写 chips 的 UI 层(数据模型 RecipientChip 不变) |
| 14 | TooManyParticipants 不用 Toast | ContactPickerScreen events 分支 | 改行内错误/chips 上标红,事件语义保留 |
| 15 | 消息多选功能(对照 legacy 菜单) | ConversationScreen 两处:res/menu/conversation_menu.xml(单条菜单)+ conversation_fragment_select_menu.xml(选择模式) | 对话框动作:复制/删除/查看详情/转发 |
| 16 | 气泡补发送时间 + 卡号(SIM)标识 | MessageBubble 尾注 //TODO | 对照 legacy ConversationMessageView 元信息行;时间格式复用 legacy |
| 17 | 居中时间分组(日期分隔行) | ConversationScreen items 前 //TODO | 按 received_timestamp 分组插分隔项 |
| 18 | 会话列表多选菜单对照 | ConversationListScreen 顶栏:res/menu/conversation_list_fragment_select_menu.xml | 现有选择模式动作对照 legacy 补齐 |
| 19 | ConversationListEntry 改 SwipeToDismissBox 重构 | ConversationListEntry //TODO | = #2 滑动删除的实现载体(归档/删除双向),合并销账 |

**随标注同到的工作树改进(已原样提交,用户手笔)**:气泡 SelectionContainer 文本可选、
FAB 加 Create 图标、isLoading 分支改首启占位 EmptyList、ConversationListCard→Entry 改名、
ContactPickerViewModel catch 内 ensureActive()(取消不被吞)、MessagingNotifierImpl FQN import 清理。
