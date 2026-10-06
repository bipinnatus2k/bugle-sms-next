# S10 票面:TODO 全景清账(A+C 实施,B/D 登记,E 不动,2026-10-07 立案)

目标:清掉项目内全部可行动 TODO。2026-10-07 grill-with-docs 全量盘点 55 处 TODO 注释
(35 文件),按五类拍板处置;本票只实施 A/C 两类,B/D 登记,E 原样。

来源:2026-10-07 grilling 会话(Q1-Q15);s8-polish.md 用户代码标注清单
#10-13/#18/#19(+ #2 合并)的实施载体。
前置:分支 modern/s10-todo-sweep(自 modern/s9-write-paths);paging 3.5.1 已在
version catalog(runtime+compose 两条目)未用,零新增依赖风险。

## 范围对账(55 处注释 → 五类)

| 类 | 规模 | 处置 |
|---|---|---|
| A 现代·性能/UI 回补 | 8 项(paging 家族×5 面、ChipTextField、多选菜单对照、SwipeToDismissBox) | **本票实施** |
| B 现代·数据建模(W2 存疑点族) | 3 项(约 8 处注释:MessageMapper×3、ConversationMapper×4、ConversationListMapper×1 引用) | **Q11 拍板先不做**:TODO 原样保留,登记不排期 |
| C 现代·基建(Y3 FGS) | 1 项(FgsWindowImpl 两处) | **本票最小收口** |
| D legacy AOSP 注释 | ~35 处(src/、:app java、:mmslib) | 下一会话另票:逐条审,可修实施、不可修处置(wontfix/缓议) |
| E 散文与资源注释 | ~10 处(KDoc 出处叙述、proguard.flags、mms_config.xml 等) | 不动 |

worktree 脏改动说明:ContactsContractContactRepository.kt 两行 `//TODO: paging+flow懒加载`
(未提交)是 A 类组成部分,随 T10.3 首提交折入。

## 拍板记录(2026-10-07 grilling Q9-Q15)

| 决策点 | 结论 |
|---|---|
| Q9 分期 | 期2 Paging 家族 → 期3 UI 回补;Y3 独立随时插队;单分支 stacked commits |
| Q10 消息流 paging | Paging3 统一;预登记降级预案(见 T10.2) |
| Q11 W2 四项拍板 | **先不做**(B 类整体延后) |
| Q12 Y3 范围 | 最小收口(a);豁免面增强(b)登记遗留不实施 |
| Q13 多选菜单对照 | 补 block + add_contact(均限单选);修顶栏 guard |
| Q14 滑动语义 | legacy 对齐:默认双滑=归档(undo);swipeToDelete 开→右滑=删除 |
| Q15 D 类含义 | 下会话逐条审:可修的实施修复,不可修的出处置结论 |
| 库引入形态 | maven 直引;编译冲突才抽源码 vendor(用户授权) |

## 任务分解(每项独立提交 + 测试门)

**T10.1 会话列表 Paging(s8 #11)**
- `ConversationDao.observeConversationListRows` → Room PagingSource(conversation_list_view
  查询原样分页,排序/归档过滤不变);
- `ConversationRepository` 增 paged 读面(接口加方法 → test fakes 全量同翻,已知
  ConversationListViewModelTest/ContactPickerViewModelTest 等多处 override);
- `ConversationListViewModel` 迁 LazyPagingItems;**选中态重构**:_selectedIds 旁增
  id→{sortTimestamp, destination} 快照 map(toggle 时捕获),archiveSelected/deleteSelected
  不再依赖 latestItems 全量(paging 后全量不可得;destination 为 T10.5 block 所需);
- 保序语义:scroll-to-newest 信号(firstVisibleItemIndex==0)在 LazyPagingItems 下等价,
  特征测试锁定。

**T10.2 会话流 Paging + FastScroll(s8 #10)**
- `observeMessageRows` 查询(group_concat text parts)PagingSource 化,`received_timestamp
  DESC` + reverseLayout 语义不变;
- 附件分组:页内按 message_id 二次查询或 @Relation,实施时择一(特征测试锁语义);
- 日期分隔行:PagingData.insertSeparators(相邻项跨页可见);行模型/聚簇逻辑沿用
  deriveConversationRows 语义;
- 消息多选 selectedIds(按 id 的 Set)跨页语义不变;
- **降级预案(预登记)**:insertSeparators 跨页分隔符出现不可接受复杂度 → 本面改手动
  增量加载(GalleryRepository.loadPage 先例),其余面保持 Paging3;
- FastScroll(fastscroller material3)接消息流 LazyColumn。

**T10.3 联系人 Paging + FastScroll(s8 #12;含 worktree 脏改动折入)**
- `ContactRepository` 增 paged 读面;ContentResolver 自写 PagingSource
  (LIMIT/OFFSET 窗口化,SORT_KEY_PRIMARY 锚定;frequent 走 strequent URI 集合小,
  保持全量);
- searchContacts 走 CONTENT_FILTER_URI + LIMIT 分页;
- `ContactPickerViewModel/Screen` 迁 LazyPagingItems(保留全量 frequent 区);
- FastScroll 接联系人列表。

**T10.4 收件人输入 ChipTextField(s8 #13)**
- 引 `io.github.dokar3:chiptextfield-m3`;替换 ContactPickerScreen 弃用 ChipsRow
  (:143-168);RecipientChip 数据模型不变;avatar 用 ContactAvatar 作 chip leading;
- addContact 去重/上限逻辑与既有测试(ContactPickerViewModelTest/AddParticipantsPickerTest)保持。

**T10.5 多选菜单对照(s8 #18)**
- SelectionTopBar 补 block(单选启用,走既有 setDestinationBlocked → LegacyConversationOperations
  委托面)+ add_contact(单选启用,走既有 UIIntentsImpl.launchAddContactActivity);
- 修 ConversationListScreen:128 被注释的顶栏 `if (selectionMode)` guard;
- 注:s8 #3(per-entry VM 作用域/多选态残留)不在本票,维持登记。

**T10.6 SwipeToDismissBox(s8 #2 + #19 合并销账)**
- ConversationListEntry 包 SwipeToDismissBox:默认双滑=归档(undo snackbar);
  `SettingsRepository.swipeToDelete` 开启→右滑=删除(偏好已迁 DataStore,SettingsModels
  .swipeToDelete 已存在);
- 写走既有委托面(repository.archiveConversation/deleteConversations),会话列表写族收编
  (roadmap 另案)不受影响。

**T10.7 Y3 FGS 最小收口(C 类)**
- FgsWindowImpl 两处过时注释定案:manifest 已注册(8f7b9b69,S7b L4)、Y3 发送链翻转已
  合并、真机已验收——TODO 前提失效;
- `SEND_HARD_TIMEOUT_MS` 与 shortService 180s 上限关系核实,落实 clamp 或注释定案;
- phase-3.md 回写真机验收结论(落档前向用户索取一句话结论);
- 豁免面增强(Q12-b:排水协程持 WorkManager 豁免上下文/QueuePokeWorker expedited 策略)
  登记 roadmap 遗留,不实施。

## 依赖与顺序

```
T10.1 列表 ──→ T10.2 会话流 ──→ T10.3 联系人     (DAO/repo 同层,风险递增,串行)
   │                                              │
   └──→ T10.5 多选对照 / T10.6 滑动               └──→ T10.4 ChipTextField
T10.7 Y3 收口(独立,随时插队)
```
T10.5/T10.6 改 T10.1 翻转后的 ConversationListScreen;T10.4 改 T10.3 翻转后的
ContactPickerScreen——期3 后置原因。

## 库依赖(2026-10-07 拍板 maven 直引)

- androidx.paging runtime+compose 3.5.1(catalog 已备,:core:data + 3 个 feature 模块加依赖);
- `io.github.dokar3:chiptextfield-m3`(Apache-2.0,Maven Central 取实施时最新稳定版);
- `io.github.oikvpqya.compose.fastscroller:fastscroller-core` + `fastscroller-material3`
  (Apache-2.0);
- 任一引入编译冲突 → 抽源码 vendor 入仓,票据登记替换。

## 验收门(每项)

- 全仓测试绿(:app Robolectric 基线 806 + 各模块 JVM/Robolectric 套件);
- paging 三面真机冒烟(用户手动;主机无虚拟化);
- 滑动/多选真机冒烟;
- 提交前必查 git diff(用户可能同步编辑 worktree);非交互提交用 gpgsign=false 覆盖。

## 收尾销账

- s8-polish.md:#2/#10/#11/#12/#13/#18/#19 销账(逐条动手前在该文件先销);
- roadmap 回写:S10 完成条目;B 类 W2 延后(登记不排期);D 类下会话另票;Y3 豁免面增强遗留;
- TODO 复扫:`rg TODO --glob '*.kt' --glob '*.java'` 剩余应恰为 B 类 ~8 处 + D 类 ~35 处
  + E 类 ~10 处,零 A/C 类残留。

## 回写

(待开工)
