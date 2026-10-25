# S8 条目池:打磨项(非线性,随时插队,2026-10-03)

条目间互不依赖;标注了与主线票的天然汇合点。每条动手前先在本文件销账。

| # | 条目 | 来源 | 汇合点/备注 |
|---|---|---|---|
| 1 | widget 打磨:深色主题变体、LARGE/MEDIUM/SMALL 尺寸档、列表"更多会话"尾行+头部点击回列表、预览图 | s5-widgets.md:22-24 | 无依赖 |
| 2 | ~~会话列表滑动删除手势(归档)~~ | s1-settings.md:33 | **已销账(S10/T10.6,81592c44)**:SwipeToDismissBox 双滑归档 + undo snackbar + swipeToDelete 右滑删除 |
| 3 | Nav3 升 1.2 稳定线 + `lifecycle-viewmodel-navigation3` per-entry VM 作用域(修多选态残留) | ConversationListEntries.kt:38-45 登记欠账 | Nav3 已 1.2.0 stable(2026-09 核实);需同步核对 catalog 其余升版空间 |
| 4 | 通知 deleteIntent 接线(失败通知删除动作) | s4-notifications.md:21-24 四差异之一 | 无依赖 |
| 5 | VCard 详情"添加到联系人" | s3b-entry-flips.md:16 | 无依赖 |
| 6 | UIIntents 现代化收口 | s4 真机反馈二 | 与 S7b L3 自然汇合,可提前设计 |
| 7 | 企业(ENTERPRISE)联系人目录支持 | s2-contactpicker.md:18 | 按需求反馈决定做不做 |
| 8 | ~~D1 增量:环形日志、MMS PDU 注入、时间偏移、ADB 广播驱动~~ | d1-debug.md:36-38 | **环形日志 + ADB 广播导出已销账(S11/T11.4,30a166cf + 复审)**;PDU 注入/时间偏移仍开放(d1-debug.md 票存) |
| 9 | **ISSUE-001**:失败通知可观察守卫根因 | open-issues.md | 不排期:等真机复现 → D1 诊断定位树两腿排查;缓解已上线 |

设备依赖项(ISSUE-001、widget 真机项)随真机反馈插队,不等票序。

## 用户代码标注清单(2026-10-04 真机评审,TODO 直接标在源码;本票销账来源)

| # | 项 | 标注位置 | 备注/依赖 |
|---|---|---|---|
| 10 | ~~会话消息流 Paging 懒加载 + FastScroll~~ | ConversationScreen.kt(消息 LazyColumn) | **已销账(S10/T10.2,41504150)**:DAO @Relation 分页 + insertSeparators 分隔行 + FastScroll 0.3.2 |
| 11 | ~~会话列表 Paging 懒加载~~ | ConversationListViewModel UiState.items + ConversationListScreen | **已销账(S10/T10.1,1abe916a)**:DAO PagingSource + 选中快照 |
| 12 | ~~联系人列表 Paging 懒加载 + FastScroll~~ | ContactPickerViewModel UiState + ContactList;库:github.com/oikvpqya/fastscroller-compose-multiplatform | **已销账(S10/T10.3,253aae22)**:自写 ContentResolver PagingSource(LIMIT 参数窗口化)+ 搜索分页 + FastScroll |
| 13 | ~~收件人输入换 ChipTextField~~ | ContactPickerScreen(chips 区,现 ChipsRow 标注"弃用");库:github.com/dokar3/ChipTextField | **已销账(S10/T10.4,7794e4f6)**:0.7.3 源码 vendor(:core:chiptextfield;maven 构件 Kotlin/material3 不兼容,票据预授权);RecipientChip 模型不变 |
| 14 | ~~TooManyParticipants 不用 Toast~~ | ContactPickerScreen events 分支 | **2026-10-25 审计销账:实现已在 HEAD**:ContactPickerScreen「TooManyParticipants 不用 Toast → Snackbar」(S7a.5 用户裁决注释,挂 Scaffold 宿主),events 分支保留。出入:票面 remedy"行内错误/chips 上标红"实落为 Snackbar 形态 |
| 15 | ~~消息多选功能(对照 legacy 菜单)~~ | ConversationScreen 两处:res/menu/conversation_menu.xml(单条菜单)+ conversation_fragment_select_menu.xml(选择模式) | **2026-10-25 审计销账:实现已在 HEAD**:长按浮层首项「多选」进入选择模式(S7a.5 P-B 门控)+ MessageSelectionTopBar 顶栏(旧 ActionMode 同款承载:Close+计数+动作+溢出;单条动作恰选一条时按可见性显示,删除对任意选中集生效)+ ConversationViewModel「批量删除选中消息(多选动作条;逐条入队)」。出入:票面 remedy"对话框动作:复制/删除/查看详情/转发"实落为选择顶栏形态,动作集更全(含分享/保存附件/重发/下载) |
| 16 | ~~气泡补发送时间 + 卡号(SIM)标识~~ | MessageBubble 尾注 //TODO | **2026-10-25 审计销账:实现已在 HEAD**:ChatBubble「是否显示 meta 区段(时间 + SIM 卡号)」(showsMeta,与更新一条同簇整段抑制,同旧 ConversationMessageView);卡名解析 = ConversationScreen「气泡卡号名解析(S7a.5 P-C)」,时间格式复用 legacy getMessageTimeString 语义(MessageTimeFormat「气泡时间行(S7a.5 P-C)」) |
| 17 | ~~居中时间分组(日期分隔行)~~ | ConversationScreen items 前 //TODO | **2026-10-25 审计销账:实现已在 HEAD**:ConversationScreen「居中日期分隔行(S7a.5 P-D)」(fillMaxWidth 居中 + conversation_date_separator tag);分组派生 = ConversationRows 的 deriveConversationRows/dateSeparatorBetween(跨日判定单一语义源) |
| 18 | ~~会话列表多选菜单对照~~ | ConversationListScreen 顶栏:res/menu/conversation_list_fragment_select_menu.xml | **已销账(S10/T10.5,4cd522f8)**:单选 block(→ setDestinationBlocked)+ add_contact(→ UIIntents)+ 顶栏 guard 修复 |
| 19 | ~~ConversationListEntry 改 SwipeToDismissBox 重构~~ | ConversationListEntry //TODO | **已销账(S10/T10.6,81592c44,与 #2 合并)** |

**随标注同到的工作树改进(已原样提交,用户手笔)**:气泡 SelectionContainer 文本可选、
FAB 加 Create 图标、isLoading 分支改首启占位 EmptyList、ConversationListCard→Entry 改名、
ContactPickerViewModel catch 内 ensureActive()(取消不被吞)、MessagingNotifierImpl FQN import 清理。

## 评审追认销账(2026-10-06 架构评审:票据外已完成工作入账,逐条追认,无剩余动作)

| 提交 | 内容 | 约束冲突说明 |
|---|---|---|
| 7679ca28 | LicenseActivity 主题现代化:Holo.Light.Dialog → DeviceDefault.Dialog.NoActionBar | 越出 P5"Theme 不动"约束,用户自用现代化方向,追认 |
| d0502028 | Manifest 去 screenOrientation ×16(Android 15 起该属性被忽略) | 票据外 manifest 清理 |
| 83e4cb44 | 备份与数据提取规则收口(fullBackupContent=false + dataExtractionRules) | 票据外 Android 12+ 合规 |
| e9748509 | SnackBar 三件套 + UiUtils.showSnackBarWithCustomAction + snack_bar.xml 死代码删除 | L1 曾登记"保留",复扫零消费方后推翻登记 |
| c9034e8e | :mmslib 模块抽取 + :app 侧 PduPersister 族迁 app/src/main/java | 越出 P8"Java 原样零改动"(仅移动非改写);ADR-0001 已补记 |
| cc59a776 | 五活动 Compose 直挂 + res/layout、res/menu 清空 + Compose 顶栏收口 | S3b/S7 线自然收口,票据未单列 |

注:Android.bp/CleanSpec.mk/ForceProguard.mk/com.android.messaging.allowlist.xml
四件套删除是**待办**(hygiene-boundaries 票 T2.6),不在本表销账。
