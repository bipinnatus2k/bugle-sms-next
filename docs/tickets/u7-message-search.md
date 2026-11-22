# U7: 短信复合搜索(关键词 × 卡号)

立案:2026-11-08。请求来源:用户点名"添加短信搜索功能,支持按关键词、卡号等复合搜索"。

## 范围

- **功能面**:一个 Nav3 搜索目的地(主列表/归档页顶栏搜索图标进入),支持
  - 关键词维:`parts.text`(文本部件三 MIME)与 `messages.mms_subject` 的**子串**匹配;
  - 卡号维:按自身订阅 subId 过滤(`messages.self_id → participants.sub_id`);
  - 复合语义:两维 AND;单给一维 = 只按该维筛;两维全空 = 提示态(不展示全库浏览)。
- **数据面** `:core:data`:新 `SearchDao` + `RoomSearchRepository`,单 SQL 承载全部复合形态;
  Hilt 绑定入图(`DataModule`),领域面暴露 `SearchRepository`(`:core:domain`)。
- **不搬的旧物**:本仓库 AOSP 基线本就不含 SearchActivity(初始导入 2015-08-11 即如此,
  全历史盘点仅存 5 个从未被引用的 `ic_search_light.png` 孤儿资源,2022-02-17 e0fd2163
  清理删除;`search_view_text_cursor` 颜色 token 零引用)——搜索从零为 clean-room 设计,
  无 legacy 语义对齐负担。

## 设计(deep module 落位)

**外部缝 = `:core:domain/SearchRepository.kt`:一个接口一个方法 + 两个值类型。**

```
SearchRepository.searchMessagesPaged(query: MessageSearchQuery): Flow<PagingData<MessageSearchResult>>
MessageSearchQuery(keywords: String = "", subIds: Set<Int> = emptySet())
MessageSearchResult(messageId, conversationId, conversationTitle, text, receivedTimestamp, subId)
```

深度 = 检索语料、转义、大小写口径、卡号链、标题解析、分页窗口化全部藏进实现;
卡号滤片数据源**复用** `ConversationRepository.observeActiveSelfSubscriptions`
(活动性过滤、B1 修复语义、`SelfSubscription` 回退名全继承,不新造第二份 SIM 数据源)。
`MessageSearchQuery` 的两维缺省为空——后续加维(时间窗、是否归档、参与者)零接口破坏。

**SQL 形状(单查询收口,四种复合形态一体)**:外层 FROM 带三个 LEFT JOIN 子查询
——①文本聚合(与 `ConversationDao.observeMessageRows` 同一条 group_concat(quote('|'))
表达式,多部件展示同解码);②标题预聚合(非自身参与者名三级回退
`IFNULL(full_name, IFNULL(display_destination, normalized_destination))`,语义与
`observeConversationTitle` 一致;group_concat 无序,群多名列表的排序存展示差,1:1
恒精确);③`participants` 行取 sub_id(QueueDao.findSubIdForMessage 同链)。
命中谓词:`EXISTS(parts 三 MIME 且 COALESCE(text,'')<>'' 且 text LIKE pattern) OR
mms_subject LIKE pattern`。卡号维走哨兵 `filterBySubs`(`= 0` = 全库;`<> 0` 时
`sub_id IN (:subIds)`),避免两份 SQL;Room 不吃空集合 IN,关闸时绑占位元素 -1。
排序 `received_timestamp DESC, _id DESC`(键二补全序,LIMIT/OFFSET 分页防同刻跨页重排——
消息流的排序不带头列是因为其复合索引自带会话维度,搜索跨会话无索引序)。

**裁定记录**:
1. **LIKE 而非 FTS4**:Room `@Fts4` 的 tokenizer(unicode61/porter)对 CJK 连续串
   不做词级切分,中文子串检索会整段漏("验证码"搜不进"您的验证码是 8848");ICU tokenizer
   的可用性/切分行为随平台漂。LIKE 对中英无差别、零 schema 变更(不加虚表即可,
   schema parity 纪律下不加表 = 不升版本,已验证 DAO 追加无需 migration)。代价 =
   每 300ms 防抖窗口一次 parts 扫描,大库可观测后如需收敛再立票(候选:首字符前缀
   索引/应用自行维护的词表/中文按字 FTS——皆另票,不在本票)。
2. **语料 = 应用自有库**(ADR-0003 真相源;telephony 是互操作镜像)。三写链
   (接收/发送/同步窗口)保证后应用库与 telephony 收敛,搜索只读自有库一面。
3. **结果 = 平铺消息行,不按会话分组**:点击即开所属会话;按会话聚合(每组取最新
   命中 + 计数)是另一个更重的 SQL 层,留给后续票(`MessageSearchQuery` 加维不动接口)。
4. **高亮在展示层**(feature 屏的 `highlightedText`):大小写折叠与 LIKE 的 ASCII
   折叠口径一致;Unicode 折叠改变长度(土耳其 İ)时整体放弃高亮,禁止用折叠索引切原文。
5. **草稿剔除/归档不剔除/拉黑不剔除**:归档与拉黑是列表呈现位,消息内容仍属检索范围;
   草稿剔除与我们消息流同谓词(`message_status <> 3`)。

## 文件清单

| 层 | 文件 | 说明 |
|---|---|---|
| domain | `core/domain/.../SearchRepository.kt` | 接口 + Query/Result 值类型,+契约 KDoc |
| data | `core/data/.../dao/SearchDao.kt` | `pagingSearchMessageRows` + `MessageSearchRow` 载体 |
| data | `core/data/.../mapping/MessageSearchMapper.kt` | 行 → 领域(复用 concatenatedPartsToText) |
| data | `core/data/.../RoomSearchRepository.kt` | 转义/空维快速路/哨兵绑定 + Pager |
| data | `core/data/.../BugleDatabase.kt` | `abstract fun searchDao()`(不触 schema,无版本升级) |
| data | `core/data/.../di/DataModule.kt` | `searchDao` + `searchRepository` 两个 @Provides |
| feature | `:feature:search`(新模块) | NavKey / Screen / VM / Entries + strings;`ChatListRow` 行消费面 |
| app | `app/.../AppNavHost.kt` | `messageSearchEntries` 聚合 + 列表 `onOpenSearch` 入栈守卫 |
| app | `app/build.gradle.kts` / `settings.gradle.kts` | 模块挂链 |

会话列表侧改动:`ConversationListScreen` 的 `ListTopBar` 加搜索图标
(两模式同挂,搜索不按归档桶过滤),`ConversationListEntries` 加 `onOpenSearch` 出参。

## 测试

- `RoomSearchRepositoryTest`(:core:data;execSQL seed,ConversationDaoTest 同款操作路径):
  中文/ASCII 子串命中、`%`/`_`/`\` 字面化(未转义通配会误伤的判别串)、主题语料与
  展示回退、多文本部件接行拼接(含引号编码解包)、草稿/纯附件剔除、卡号维三形态
  ({0}/{1}/{0,1} + 未解析 self 剔除)、维间 AND、标题三级回退与群逗号连接、
  全序分页窗口(同刻两行 _id 定序)、parts 写失效重放链。
- `MessageSearchScreenTest`(:feature:search;staticPagedFlow 替身):无复合维提示位、
  结果行渲染 + 点击路由(真实点击落全行)、卡号滤片渲染与翻选回写(含空名兜底串)、
  搜索框回写、无结果占位。
- `ConversationListScreenTest` 追加两法:ACTIVE 模式搜索图标点击路由 + ARCHIVED 模式
  图标存在(每法一次 setContent)。

## 遗留(登记未排期)

- VM 本体无单测(debounce/换代为 UI 无感调节面,行为锁在数据层与屏幕层两缝);
  若入稳定期再补计时面 Turbine 测试。
- 多关键词 AND(空格拆 term)、按会话分组结果、时间窗维——`MessageSearchQuery`
  加维可承,另票。
- LIKE 扫描在大存量库的真实时延未测(本仓无真机;`ConvEntryPerf` 桩思路可复用:
  pager.load 起止打点)。
- legacy `ConversationListActivity` 的 Java ActionBar 溢出菜单未加搜索项
  (Compose 顶栏已全局覆盖;Java 菜单是活入口但非现代界面主面)。

## U7-b 追加(2026-11-09):关键词高亮主色化 + 会话页锚定位

用户验收迭代的第二刀,两件事:

1. **关键词高亮从「仅加粗」升级为「primary 主色 + 加粗」**(命中段直接可见于
   onSurfaceVariant 正文):`MessageSearchScreen.highlightedText` 加 `highlightColor`
   入参(调用点传 `MaterialTheme.colorScheme.primary`),纯函数保持无组合依赖;
   Unicode 折叠改写长度(土耳其 İ)时整体放弃高亮的安全回退不变。
2. **点击结果锚定位**("跳转到具体短信条目的位置"):整链 =
   - **意图面**:`UIIntents.launchConversationActivityFocusMessage(context,
     conversationId, focusMessageId)` 新抽象重载 + `UI_INTENT_EXTRA_FOCUS_MESSAGE_ID`
     extra(独立重载不给 5 参签名加可空参——意图家族的全部既有调用点零改);
     `ConversationActivity` 读 extra → `bindConversationScreen(activity, conversationId,
     focusMessageId)` → `ConversationViewModel.Factory.create(conversationId,
     focusMessageId)`(双 String assisted 参数按 Dagger 校验带 @Assisted 标识符)。
   - **序事实缝**:`ConversationRepository.readMessageStreamOrder(conversationId)`
     一次性读(非草稿消息 (id, 本机时刻) 全列,DESC 与分页流同序)——
     `ConversationDao.readMessageStreamOrderRows` + `RoomConversationRepository` 实现
     + 接口成员波及的 13 处测试 fake 统一补 override(编译驱动)。
   - **同构序前提**:`ConversationDao.pagingMessageRows` 的 ORDER BY 补
     `, _id DESC` 断序键(received_timestamp 同刻行在 LIMIT/OFFSET 下原无全序;
     锚行位与列表两侧必须同一条全序才不错位;异刻行零行为差,既有分页断言不涉)。
   - **行位换算**(展示语义归 :feature:conversation——分隔行模型的所有者):
     `ConversationRows.jumpRowIndexForMessage(trace, anchorId)` 纯函数 =
     `deriveConversationRows` 插行规则的纯回放(`dayDiffers` 时点谓词抽出与
     `dateSeparatorBetween` 共用,单一语义源);"锚分离行数 + 之前消息行数"给出
     reverseLayout LazyColumn 的 items index。
   - **屏幕消费**:`ConversationViewModel.jumpTargetRow: StateFlow<Int?>` 进场
     一次性换算(init 内 launch,anchor null/不可解析 = null = 普通打开);
     `ConversationScreen` 的 `LaunchedEffect(jumpTargetRow, rows.itemCount)` 在
     行数覆盖锚位时 `scrollToItem(target)` 后调 `viewModel.jumpApplied()` 置空
     ——一次性消费,分页失效刷新不回跳。`listState` 相应从消息区 Box 内 hoist 出来。

**测试**:`ConversationRowsTest` 三例换算(三组跨日对齐 deriveConversationRows keys /
同日组无中隔 / 缺锚 null);`ConversationViewModelTest` 三例(fake trace → 锚行位 2、
apply 后消费、缺锚恒 null);`ConversationDaoTest` 三例(序读 DESC+断序+剔草稿+跨会话
隔离、不可解析 id 空序、分页同刻断序 `_id DESC`);`MessageSearchScreenTest` 点击落点
改 (会话 id, 锚消息 id) 两参断言;既有 fake 一律 = 空序(U7-b 未触达即不跳)。

**登记未排期(U7-b 增量遗留)**:
- 有竞态落点差:trace 快照读取→分页装载窗之间若新消息落库,锚位可能偏移
  (新消息按 DESC 插流头,锚位 +n);窗口极小(ms 级),不做重算。
- 定位行仅停靠视觉底部,无目标气泡强调(闪烁/描边)——可另票。
- 锚不可解析(消息已删)静默不跳,无 toast(与"普通打开"同路径)。

## U7-c 追加(2026-11-22):m3 SearchBar 整屏 search view 迁移补完

搜索框从 `Scaffold.topBar` 的 `Row(IconButton + TextField)` 迁到 m3 `SearchBar`(形态 A,
**整屏 search view**:`expanded = true` 常开,Scaffold 退役)。

**topBar 态为何不可行(WIP 4 红断言根因,material3 1.4.0 源码坐实)**:`SearchBarLayout`
在展开态测量 `height = lerp(startHeight, maxHeight, animationProgress)`(SearchBar.kt
L2234)= 父约束最大高度——挂在 topBar 即吞掉整屏,body(滤片/结果/占位)被挤出屏幕;
`MessageSearchScreenTest` 4 条 body 断言全红,仅碰字段的 `searchField_forwardsInputToQueryChange`
幸存。且 `SearchBar` 内置 `PredictiveBackHandler(enabled = expanded)`(L569),配 no-op
`onExpandedChange` 会吞掉系统返回。

**落地**:
- **屏根**:根组件 = `SearchBar(inputField, expanded = true, onExpandedChange, content)`;
  content = 滤片条 + 结果区三分支(原 Scaffold body 原样搬入),底部自补
  `WindowInsets.navigationBars`(SearchBar 默认 windowInsets 只含 systemBars 的
  Horizontal + Top;基座 Activity 已 edge-to-edge)。
- **返回接管链**:系统返回(手势带 m3 predictive-back 缩放 / back 键)→ SearchBar 的
  `PredictiveBackHandler` → `onExpandedChange(false)` → `onBack()`;屏级 `BackHandler`
  退役(双注册互相覆盖)。InputField 聚焦只发 `onExpandedChange(true)`(L1683),与常开
  形态互不干扰。
- **InputField 面**:`singleLine` 与 `imeAction = Search` 由组件内部 BasicTextField 硬编码
  (L1691-1695),签名不占;`onSearch = {}`(实时检索每击键已回写,IME search 不重发);
  leadingIcon = back 箭头、trailingIcon = 清空(现状);`testTag("message_search_field")`
  与进入即聚焦(focusRequester)保留——测试标签零变化。
- **候选否决**:`TopSearchBar` 是有状态组件(需 `SearchBarState` +
  `ExpandedFullScreenSearchBar` 配对),不适合常开搜索屏;WIP 里 import 即错候选,已移除。

**视觉变更**:整屏底色 = m3 search-view 容器色(默认 tokens 经 BugleTheme 的
lightColorScheme 兜底 = surfaceContainerHigh 面),字段与结果间有 m3 divider;IME 底垫与
平板形态(>720dp 字段宽上限 / DockedSearchBar)未处理,与旧屏同基线。

**测试**:`MessageSearchScreenTest` 5 既有零改动恢复绿;新增 `backArrow_firesOnBack`(箭头
点击)与 `systemBack_firesOnBack_viaSearchBarPredictiveHandler`
(`onBackPressedDispatcher.onBackPressed()` → 空流路径 → onBack)两枚回归锁;rule 换
`createAndroidComposeRule<ComponentActivity>` 取 `.activity` 句柄
(ConversationBubbleGestureTest 同款先例)。
