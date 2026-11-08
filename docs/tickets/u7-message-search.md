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
