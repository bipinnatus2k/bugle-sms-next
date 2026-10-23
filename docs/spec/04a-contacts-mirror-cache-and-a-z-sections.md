# 规格 ④a：通讯录镜像缓存 + A-Z 区段

> 状态:**规格就绪，待实现**。写票日期 2026-10-22，工具链同 ⑤ 的头部(foundation/material3/ui
> 解析实值来自 ⑦/③ 的实测)。写票人 = 设计方 A。实现方 B 照本票逐字执行;与代码矛盾
> **停下来报告,不要自行改数值**(`docs/adr/0005`)。
>
> **探针状态**:本票写票期**未立探针**。§3 的每条锚都是 `git grep` 实测;标
> **`[待探针]`** 的条目是推定,B 落地前先量(§11.5),读数写回表里,探针文件交付时删。
>
> 本票是四张里唯一会**动 schema** 的一张,所以它的门禁比别家重。

---

## 0. 本票为什么存在，以及它**不是**什么

**是什么**:把"选人页读通讯录"这件事从**每次直查 provider**换成**读本地镜像**,并在镜像上做出
A-Z 区段。三件事。

1. **镜像表**。今天没有任何联系人缓存:读路径是 `context.contentResolver.query(` +
   `"uri, PHONE_PROJECTION, null, null, SORT_KEY,"`(`ContactsContractContactRepository.kt`),
   `BugleDatabase` 的 `entities` 只有 7 项、全是消息侧的表(§3 E1)。**A-Z 区段需要"按 sort key
   有序 + 可分节 + 可跳 offset"**,这三条在没有本地表的前提下都做不到——CP2 的 `LIMIT/OFFSET`
   只能给窗口,给不了"第 k 节从第几行开始"。
2. **A-Z 区段本身**。现网只有两节:`item { SectionHeader(stringResource(R.string.frequent_contacts)) }`
   与 `item { SectionHeader(stringResource(R.string.all_contacts)) }`,搜索态一节都没有(§3 E4)。
   本票把 all 那节切成字母节,并在分页序列上算得出"每节首行是第几个联系人"。
3. **把 sort key 补进域形状**。投影里 `SORT_KEY,  // 8` 查出来了却**没进 `ContactEntry`**
   (§3 E3)——分桶依据今天在被丢掉的那一列里。这是本票必须动 `ContactEntry` 的理由。

**本票不是**:

- **不是 A-Z 索引条**。字母条这个组件属 **④b**,它只消费本票产出的 anchors。本票一张票
  **不画索引条**(§13.1)。
- **不是重写收件人 chip 输入框**。`private fun RecipientChipField(` + `:core:chiptextfield`
  (vendor 包名 `com.dokar.chiptextfield`)在本票里**一个字不动**;⑤ §13.2 R-1 把
  "chiptextfield 的令牌收敛"记在本票名下,但那是**独立裁决**(§13.2 R-2)。
- **不是 participants 表的改造**。`ParticipantRefresher` 从 CP2 写 `participants` 那条链
  (姓名/头像/contact_id/lookup_key)不改;镜像表与 `participants` 是**两张表、两个用途**
  (前者"通讯录全集",后者"会话里的参与者")。把 `ParticipantRefresher` 改成读镜像是**另一步**,
  登记 §13.2 R-3,本票不做——理由:那会让 sync 写侧新增一个对镜像新鲜度的依赖,而镜像是
  best-effort 缓存,不能成为发送路径的输入。
- **不是"新建选人页"**。屏、VM、chips、建会话事务语义全部已在位,本票**换数据源 + 加分节**。
- **不做联系人的写回**(新建联系人、编辑、设默认号码)。

---

## 1. 目标 / 非目标

**目标**

- **G-A** 新表 `contact_mirror` 进 `BugleDatabase`,`version = 4,` → `5`,`MIGRATION_4_5` +
  提交的 `5.json`(照现网 `val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {`
  与 `schemas/` 里 `2/3/4.json` 的既有格式)。
- **G-B** 一条镜像同步通路(`ContactsMirrorSyncer`),全量重拉 + upsert + 清陈旧行,三个触发点
  (权限授予后 / 进选人页时镜像为空 / 周期兜底),以及 CP2 `ContentObserver` 驱动的失效重拉。
- **G-C** `allContactsPaged()` / `searchContactsPaged(query)` / `frequentContacts()` 三个
  **签名不变**、实现换成读镜像——现网调用点(`ContactPickerViewModel.kt` 的
  `"internal val contactRows: Flow<PagingData<ContactEntry>> ="`)因此**不需要改**。
- **G-D** 新增 anchors 面:`suspend fun contactLetterAnchors(): List<ContactLetterAnchor>`,
  给 ④b 用的「字母 → 该节第一个联系人在分页序列里的序号」。
- **G-E** 分桶规则是 `:core:domain` 的**纯函数**(`letterSectionOf`),不进 SQL——
  理由见 D5:进 SQL 就不可测,而且 `COLLATE` / locale 行为在 Robolectric 与真机上不一致。
- **G-F** 选人页 all 节按字母分节(frequent 节保持现状在顶部,搜索态不分节)。
- **G-J** 本票触碰到的裸 dp 收进新令牌对象(§8),并给区段头/联系人行/占位行加 testTag。

**非目标**

- 不动 `recipientLimit()` / `isPossibleDestination(raw)` 的任何语义。
- 不动 `jumpingSupported` / `prevKey = null` / `enablePlaceholders = true` 这套分页窗口语义
  (它们由 `ContactsPagingSourceTest` 锁着)——本票换的是**数据源**,不是窗口化策略。
- 不做字母条(④b)、不做"滚动时浮起当前字母"的 sticky header。
- 不做多账号 / 工作资料分组(`isEnterpriseContactId` 只出现在 legacy 绞杀区,登记 R-4)。
- 不加依赖、不动 catalog(work-runtime 与 room 都已在位,§13.1)。

---

## 2. 前置契约（照 ⑤ §2 的 P1–P14 全表，此处只列本票特有的）

| # | 契约 | 出处 |
|---|---|---|
| Q1 | `:core:domain` **零 Android import**;分桶/排序规则必须是纯函数 | ②b R15-15 的门禁手法、P3 |
| Q2 | Room 表名/version/migration **三处成对改动**:`@Database(entities = […], version = …)` + `MIGRATION_4_5` + `schemas/*.json` | 现网 `version = 4,` / `exportSchema = true,` / 已提交的 `2/3/4.json` |
| Q3 | schema JSON 是**提交物**(`// Room schema export: the generated JSON under schemas/ is COMMITTED (ticket`),漏提交 = 下一票的 migration 测试崩 | `core/data/build.gradle.kts` |
| Q4 | 迁移必须**幂等**且带存在性守卫:照 `db.execSQL(` + `"CREATE TABLE IF NOT EXISTS \`send_receipts\` ("` 的既有写法 | `BugleDatabase.kt` 的 MIGRATION_2_3 |
| Q5 | `conversations.icon` 的 `g?p=` 协议**不由本票接管**;镜像与头像协议的两条真相各走各的(②b §3 E6:`messaging://avatar/g` 存量永不被迁移改写) | ②b D 表 |
| Q6 | ②b 否掉"同步期把参与者投影成类型化列"时写的理由之一是「**④a 会再翻一倍**」(每个 participants 写入点都要重算)。本票**不得**把镜像同步变成那种耦合:镜像只服务选人页读路径 | ②b §0 |
| Q7 | 门禁写法全套照 README「门禁写法约定」+ ⑤ P11 | README |
| Q8 | 测试夹具携带被解析的输入,不算知识泄漏:门的 pathspec 要允许 test 源集出现协议串/号码字面量 | ②b R15-3 |

---

## 3. 证据表（写票时实测；每条给核验命令）

| # | 断言 | 锚(逐字)与宿主 | 核验命令 |
|---|---|---|---|
| E1 | 今天**没有任何联系人镜像表**,库里 7 张表全是消息侧 | `tableName = "conversations",` 等 7 处;`BugleDatabase.kt` 的 `version = 4,` 与 `exportSchema = true,` | `git grep -n --untracked -e "tableName =" -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/entity` |
| E2 | 读路径是 provider 直查 | `uri, PHONE_PROJECTION, null, null, SORT_KEY,` 与 `private val SORT_KEY: String =` | `git grep -n --untracked -F "null, null, SORT_KEY," -- core/data/src/main` |
| E3 | `SORT_KEY_PRIMARY` 查出来了但**没进域**:`ContactEntry` 只有 5 个字段 | `PHONE_PROJECTION = arrayOf(`(含 `SORT_KEY,  // 8`)与 `data class ContactEntry(` | `git grep -n --untracked -F "SORT_KEY,  // 8" -- core/data/src/main` |
| E4 | 现网分区只有两节,搜索态无节 | `item { SectionHeader(stringResource(R.string.frequent_contacts)) }`、`item { SectionHeader(stringResource(R.string.all_contacts)) }` | `git grep -n --untracked -F "R.string.all_contacts" -- feature/contactpicker/src/main` |
| E5 | 分页语义由三条具名常量锁着,本票不许动 | `const val PAGE_SIZE = 60`、`enablePlaceholders = true,`、`jumpThreshold = 5 * PAGE_SIZE,` | `git grep -n --untracked -F "jumpThreshold = 5 * PAGE_SIZE," -- core/data/src/main` |
| E6 | 权限缺席时返回空页而不是崩 | `private fun hasContactsPermission(): Boolean = ContextCompat.checkSelfPermission(` 与 `ContactPage(emptyList(), total = 0)` | `git grep -n --untracked -F "ContactPage(emptyList(), total = 0)" -- core/data/src/main` |
| E7 | 周期后台任务在本仓**有既有手法** | `RadioRecovery.kt` 的 `import androidx.work.PeriodicWorkRequestBuilder` | `git grep -n --untracked -F "import androidx.work.PeriodicWorkRequestBuilder" -- core/data/src/main` |
| E8 | 现成的 CP2 替身,镜像同步测试可以直接复用 | `class FakeContactsProvider private constructor() : ContentProvider() {` | `git grep -n --untracked -F "class FakeContactsProvider" -- core/data/src/test` |
| E9 | 唯一现存 **migration 行为测试**的手法(本票 T5 照此写) | `class IconBackfillMigrationTest` + `fun oneToOne_noParticipantPhoto_keepsTile` | `git grep -n --untracked -F "class IconBackfillMigrationTest" -- core/data/src/test` |
| E10 | `ContactRepository` 的公开面(本票只**新增**,不改签名) | `suspend fun frequentContacts(): List<ContactEntry>`、`fun allContactsPaged(): Flow<PagingData<ContactEntry>>`、`fun searchContactsPaged(query: String): Flow<PagingData<ContactEntry>>`、`fun recipientLimit(): Int` | `git grep -n --untracked -e "frequentContacts" -e "allContactsPaged" -- core/domain/src/main` |
| E11 | 常联系人的现网真相是 **STREQUENT(频率)**,不是 starred | `val STREQUENT_PROJECTION = arrayOf(` 与 `private data class StrequentRow(val lookupKey: String?)` | `git grep -n --untracked -F "private data class StrequentRow" -- core/data/src/main` |
| E12 | 选人屏**零 testTag**(本票要加) | `feature/contactpicker/src` 全域 `testTag` 零命中 | `git grep -n --untracked -e "testTag" -- feature/contactpicker/src; echo "EXIT=$?"`(期望 EXIT=1) |
| E13 | DI 绑定只有一处,换实现要在同一处改 | `impl: dev.bipinnatus.messaging.core.data.contacts.ContactsContractContactRepository,` | `git grep -n --untracked -F "ContactsContractContactRepository," -- core/data/src/main` |
| E14 | `participants` 表没有任何字母/排序列可复用 | `@ColumnInfo(name = "lookup_key")` 等列里没有 sort key 列 | `git grep -n --untracked -F "@Entity(tableName = \"participants\"" -- core/data/src/main` |

**`[待探针]` 四条**

- **PT-1** CP2 的 `SORT_KEY_PRIMARY` 对**中文联系人**给出的形态(拼音? 首字母? 原样汉字?)。
  这条决定 `letterSectionOf` 在中文库上会不会把所有人归进 `#`,是本票最大的未知。
  探针问题:在 `FakeContactsProvider` 里放 `sort_key_primary = "alice"` / `"张三"` / `"'quoted'"`
  / `"123 Main St"` 四种输入,量 `letterSectionOf` 的实际分桶。**不预设"支持拼音排序"**——
  量出来中文全进 `#` 也是结论,照实登记并在 §12 白名单写明。
- **PT-2** 全量重拉的规模:真机通讯录 N 行时 `contentResolver.query` 不带 `LIMIT` 的一次性读取
  在 Robolectric 与真机上的内存峰值。探针问题:`countPhoneRows(uriFor(0, Int.MAX_VALUE))` 那条
  既有全量计数(§E2 同文件)说明现网**已经在**全量计数,所以本票不算新增风险——但要量。
- **PT-3** Room 的 `PagingSource` 能否直接作为 `allContactsPaged()` 的实现体(签名要的是
  `Flow<PagingData<ContactEntry>>`)。本仓**已有先例**:`ConversationDao.kt` 的
  `fun pagingConversationListRows(archiveStatus: Int): PagingSource<Int, ConversationListView>`。
  探针只证"从 Room 源到 `map { it.toContactEntry() }` 再到 `cachedIn` 的链路编译并跑绿"。
- **PT-4** `ContentObserver` 注册在 CP2 上、在测试里被触发的那半边是否可达
  (`ShadowContentResolver` 的 notifyChange 传播)。量不到就登记为"真机复核",别记为通过。

---

## 4. 决定

| # | 决定 | 理由 / 否掉的路 |
|---|---|---|
| D1 | 镜像表 `contact_mirror`,**主键 = (contact_id, phone_number)** | 现网语义"同一联系人多号码 = 多行"(`data class ContactEntry(` 的 KDoc)。否掉的行:以 contact_id 为主键 + 号码拼串(会把号码的可寻址性毁掉,搜索要 LIKE 拼好的串) |
| D2 | 列:`contact_id` / `phone_number` / `display_name` / `sort_key_primary` / `photo_thumbnail_uri` / `frequency`(默认 0)/ `synced_at_ms`。索引:`sort_key_primary`、`display_name` | `frequency` 来自 E11 的 STREQUENT(第二趟按 lookup_key 回填)。`synced_at_ms` 是清陈旧的唯一依据(D3) |
| D3 | 同步 = **全量重拉 + upsert + `DELETE WHERE synced_at_ms < 本次运行戳`** | 否掉"双表原子换页":多一张表、多一次迁移、且 Room 的 InvalidationTracker 换页后会**整库重查**,分页列表反而全量抖动。单表 + 时间戳的抖动是局部的 |
| D4 | 三个触发点:①有权限且镜像空时进选人页拉一次;②`READ_CONTACTS` 授予后立即拉;③`PeriodicWorkRequestBuilder` 兜底(E7 的手法,周期取 WorkManager 下限)。另加 CP2 `ContentObserver` → 去抖重拉 | 现网零失效通路(E2:每次查询都新读 provider,所以"永远新鲜"是靠昂贵换新鲜的)。镜像一旦引入,**新鲜度就变成需要显式维护的东西**——这是本票的真实代价,写在这里而不是藏在实现里 |
| D5 | 分桶规则在 `:core:domain`:`internal fun letterSectionOf(sortKey: String?, displayName: String?): String`(返回 `"A"…\"Z"` 或 `"#"`)。**SQL 只负责按 `sort_key_primary` 排序** | Q1。进 SQL 的部分不可单测,且 `COLLATE LOCALIZED/BINARY` 在 Robolectric 下与真机不一致 |
| D6 | `letterSectionOf` 的规则(逐字实现这个) | ①`sortKey` 先 `trim()`、再 `removePrefix("'")`(通讯录里 `'` 前缀 = 不参与排序的惯例);②取**第一个码点**(照 ② `initialsOf` 的 `take(1)` 手法,别用 `first()` 撞代理对);③`uppercase(Locale.ROOT)` 后判定 `in 'A'..'Z'` → 该字母,否则 `\"#\"`;④`sortKey` 为 null/空 → 退到 `displayName` 走同一套;⑤两者都空 → `\"#\"` |
| D7 | `ContactEntry` 增加 `val sortKey: String?`(默认 null) | E3。默认 null 让现网所有 `ContactEntry(` 构造点(含测试 fake)不强制改 |
| D8 | anchors 的形状是**数据**:`data class ContactLetterAnchor(val letter: String, val contactIndex: Int)`,按字母升序、每字母一项、`contactIndex` = 该节第一个联系人在**联系人序列**里的 0-based 序号 | ④b 需要"点 M 跳到第几个",而 header 不是分页行 → 序号必须是**联系人**序号,不是 item 序号。④b 自己做 `contactIndex + 前面的节数`(它才知道节数),本票不参与那个算术 |
| D9 | `contactLetterAnchors()` 的实现走**一条 SQL**:`SELECT substr(sort_key_primary,1,1) … GROUP BY`(或 Kotlin 侧一次线性扫) | `[待探针]` 之外还有一条:Kotlin 侧扫需要全表驻留。**决定走 SQL 聚合**(`MIN(rowid)` 类的不适用,我们用 `COUNT(*)` 累计),因为 D11 拒绝全表驻留 |
| D10 | 搜索态**不分节**、**不返回 anchors**(照 E4 的现网语义:搜索态一个节都没有) | 分节会把搜索结果按无关的字母拆开 |
| D11 | 大列表:全表驻留**不做**。`allContactsPaged()` 保持分页;anchors 只在镜像上算聚合;节内跳转会触发一次分页窗口位移 | 通讯录 5k 行的设备上把 5k 个 `ContactEntry` 放进内存是回归,不是特性 |
| D12 | `frequentContacts()` 换成读镜像 `ORDER BY frequency DESC`,**签名与"无上限"语义不变** | E11。若镜像尚未拉过 → 返回空列表(现网是无权限返回空的同形) |
| D13 | 无权限 → **清空镜像 + 读侧空**(E6 的形状保持) | 镜像里留着上一次授权期间的数据是隐私问题,不是缓存收益 |
| D14 | 节头文案 = 字母本身(单字符),`frequent` / `all` 两节的既有资源串**不改**;新增 testTag `contact_section_${letter}` | 上游观感:字母节头就是那个字母。`all_contacts` 这一节在有字母节之后**不再画**(§12 W2),这条是行为变更,进白名单 |

---

## 4b. ④b 写票期对本票的两条修正(2026-10-22)——**实现 ④a 时以这两个口径为准**

写 ④b(字母条)时暴露出本票两条不自洽,理由与证据都写在 `04b-a-z-index-bar.md` §6,
这里只登记结论,不改上面的表(留作"当初为什么那样写"的证据,分工同 ⑦ §16.4):

- **M1(修 D9)**:anchors **不走 SQL 聚合**。走"与 ④a §5 逐字相同的四级 `ORDER BY` 有序投影
  (`contact_id` / `phone_number` / `sort_key_primary` / `display_name`)→ Kotlin 侧一次线性扫,
  首见某字母记当前序号"。理由:`contactIndex` 必须与**分页序列**同源,否则索引指错行;
  而"同序 + 聚合"需要窗口函数,本仓 Room 跑在框架 SQLite 上(minSdk 26 不保证有),
  详见 ④b §6 M1 与证据 E9。锁 = ④b T8(同序性)+ ④b G7(禁 `ROW_NUMBER` / `OVER (`)。
- **M2(修 D8/§7)**:**字母节头不是一个 `item {}`**,画在行 composable 内部;
  节头判定从 `shouldShowSectionHeader(prev, cur)` 换成
  `isSectionStart(rowIndex: Int, anchors: List<ContactLetterAnchor>): Boolean`(读 anchors 不读上一行)。
  理由:读上一行在 placeholder 装载边界会把同一字母的节头**画两次**;独立 item 会让
  "跳向未装载字母"的序号算不出来。④a D8 那句"④b 自己做 `contactIndex + 前面的节数`"因此作废
  ——④b 的算术塌成 `leading(= frequent 节头 + frequent 行数) + contactIndex`,不含节数。
  **`frequent` 的节头仍是独立 item**(现网形状不动)。T2 随之换成 `isSectionStart` 的真值表。

---

## 5. schema 契约（逐字照这个改，别自由发挥）

```kotlin
@Entity(
    tableName = "contact_mirror",
    primaryKeys = ["contact_id", "phone_number"],
    indices = [
        Index(name = "index_contact_mirror_sort_key_primary", value = ["sort_key_primary"]),
        Index(name = "index_contact_mirror_display_name", value = ["display_name"]),
    ],
)
data class ContactMirrorEntity(
    @ColumnInfo(name = "contact_id") val contactId: Long,
    @ColumnInfo(name = "phone_number") val phoneNumber: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    @ColumnInfo(name = "sort_key_primary") val sortKeyPrimary: String?,
    @ColumnInfo(name = "photo_thumbnail_uri") val photoThumbnailUri: String?,
    @ColumnInfo(name = "frequency", defaultValue = "0") val frequency: Int = 0,
    @ColumnInfo(name = "synced_at_ms") val syncedAtMs: Long,
)
```

- `@Database(entities = […, ContactMirrorEntity::class], version = 5, exportSchema = true)`。
- `MIGRATION_4_5` 用 `CREATE TABLE IF NOT EXISTS \`contact_mirror\` (` + 两条
  `CREATE INDEX IF NOT EXISTS`(Q4 的幂等形状),并**建完即空**——迁移不预填数据
  (预填要在迁移里查 CP2,那是 D13 明令禁止的耦合)。
- 提交 `core/data/schemas/dev.bipinnatus.messaging.core.data.BugleDatabase/5.json`(Q3)。
- DAO:`ContactMirrorDao`,方法只有 `upsert`(`@Upsert`)、`deleteStale(syncedAtMs)`、
  `observePagedBySortKey(): PagingSource<Int, ContactMirrorEntity>`(带
  `ORDER BY sort_key_primary ASC, display_name ASC, contact_id ASC, phone_number ASC`
  ——**四级排序**,保证分页窗口边界稳定)、`searchByQuery(query)`(同样形态)、
  `letterAnchors()`(D9)、`frequent()`。
- **`synced_at_ms` 不进投影**:`ContactEntry` 五+一字段,镜像列是同步簿记,不是域知识。

---

## 6. 同步通路契约

```kotlin
/** 通讯录镜像同步器:best-effort 缓存,不作为发送路径的输入(D4/§0)。 */
class ContactsMirrorSyncer @Inject constructor(
    private val database: BugleDatabase,
    @ApplicationContext private val context: Context,
) {
    suspend fun syncNow(): Int          // 返回写入行数;无权限返回 0 且清空镜像(D13)
    fun registerObserver(): Unit        // D4 的 ContentObserver 注册,幂等
}
```

- 第二趟 frequency 回填:`StrequentRow` 那套(现网已有投影)按 `lookup_key` 更新 `frequency`。
  **两趟之间不加事务**——频率是装饰性的,晚一拍不改变正确性。
- 去抖窗口:`[待探针]` 定,先按 `500L` ms 写并在 §12 登记(不是从上游读的)。

---

## 7. 调用点改造（`feature/contactpicker`）

- `ContactPickerScreen.kt` 的 all 节:`items(...)` 之前**不再**画
  `stringResource(R.string.all_contacts)` 那个 SectionHeader;改由
  "当前行的 `letterSectionOf` 结果与上一行不同 → 先画 `SectionHeader(letter)`" 的规则
  (规则写成 `internal fun contactListKeys(items: …)` 之类不可行,`PagingData` 在 UI 侧展开;
  **决定**:用一个纯函数 `shouldShowSectionHeader(prev: ContactEntry?, cur: ContactEntry): Boolean`
  供 UI 调,并进 T2 单测)。
- key 形态 `"search-${it.contactId}-${it.destination}"` / `"freq-${it.contactId}-${it.destination}"`
  **一个字不改**(它们是既有滚动稳定性的锚)。
- 新增 testTag:`contact_section_${letter}`、`contact_row_${contactId}_${destination}`、
  `contact_list_root`。E12 说明这是本屏**第一批** tag。
- VM 新增 `fun refreshContactMirror()`(进屏时调一次,D4 的触发点 ①),
  **不改** `contactRows` 的分流条件(那是 `if (query.isBlank()) contacts.allContactsPaged()`
  的既有形状)。

---

## 8. 令牌追加（`Dimens.kt`，只加不改数值）

```kotlin
/**
 * 名单类页面的节头与行几何(规格 ④a)。
 * 使用锚 = `git grep -n "MessagingContactList\." -- feature/contactpicker`。
 */
object MessagingContactList {
    /** 节头内缩。原 ContactPickerScreen.kt 的 `padding(start = 16.dp, top = 12.dp, bottom = 4.dp)` 三档。 */
    val sectionHeaderStartPadding: Dp = MessagingSpacing.l
    val sectionHeaderTopPadding: Dp = MessagingSpacing.m
    val sectionHeaderBottomPadding: Dp = MessagingSpacing.xs

    /** 联系人行的水平/垂直内缩。原 `padding(horizontal = 16.dp, vertical = 10.dp)`。 */
    val rowHorizontalPadding: Dp = MessagingSpacing.l
    val rowVerticalPadding: Dp = 10.dp

    /** 头像到文案的缝。原 `padding(start = 12.dp)`。 */
    val avatarGap: Dp = MessagingSpacing.m

    /** 分页未装载占位行高。原 `Box(modifier = Modifier.fillMaxWidth().height(60.dp))`(两处同值)。 */
    val placeholderRowHeight: Dp = 60.dp
}
```

- `rowVerticalPadding = 10.dp` 与 `placeholderRowHeight = 60.dp` 是**票私有档**,
  不开进 `MessagingSpacing`(同 ⑤ §8.3 的同一手法与理由)。
- **进 `DesignTokenContractTest`**:补一条 `contact list scale is 16 12 4 16 10 12 60`(七档逐字取值),
  分工照 ⑦-r4 C-22:**关系式锁不住取值**(②/③/⑦ 每张新令牌票都补这一条,本票不能漏)。
- 注意 `60.dp` 与 ③ 的 `MessagingBubble.placeholderRowHeight = 56.dp` **值不同、语义相同**
  ("分页未装载占位行")。本票**不合并**它们(合并 = 改会话页观感,属 §12 之外的白名单)。
  登记 §13.2 R-5:两档要不要统一,等 ⑥/⑦ 之后看有没有第三处。

---

## 9. 交付文件清单

**新增**:`core/data/…/entity/ContactMirrorEntity.kt`、`core/data/…/dao/ContactMirrorDao.kt`、
`core/data/…/contacts/ContactsMirrorSyncer.kt`、`core/domain/…/ContactSection.kt`
(`letterSectionOf` + `ContactLetterAnchor` + `shouldShowSectionHeader`)、
`core/data/schemas/…BugleDatabase/5.json`;测试
`ContactsMirrorSyncerTest`、`ContactMirrorDaoTest`、`LetterSectionRuleTest`、
`ContactMirrorMigrationTest`、`feature/contactpicker/…/ContactPickerSectionTest`。

**修改**:`BugleDatabase.kt`(entities/version/MIGRATION_4_5)、`DataModule.kt`(E13 那处绑定 +
新 syncer 的提供)、`ContactsContractContactRepository.kt`(三个方法换源 + anchors 新增)、
`core/domain/ContactRepository.kt`(只加 `contactLetterAnchors()`)、
`ContactEntry`(加 `sortKey`)、`ContactPickerScreen.kt`/`ContactPickerViewModel.kt`(§7)、
`Dimens.kt`(§8)。

**删除**:无。**新增依赖:无**(§13.1)。

---

## 10. 测试规格（T1–T12）

- **T1** `letterSectionOf` 全谱(纯函数,无 Robolectric):`"alice"→A`、`"Žižek"`→`#`(非 A–Z 字母,
  **别**顺手做变体折叠,D6 只认 ASCII 档)、`"'quoted"→Q`、`"  bob"→B`(trim)、`null→` 退 displayName、
  `""`+`""`→`#`、`"123 Main"→#`、`😀"→#`(码点安全:第一个码点不是字母)。
- **T2** `shouldShowSectionHeader`:同节不重复画、换节画、首行画、搜索列表恒 false(D10)。
- **T3** `MIGRATION_4_5` 幂等(照 E9 的手法):跑两次不炸;旧库升上来表存在且**为空**。
- **T4** syncer 用 `FakeContactsProvider`(E8):写入行数、`frequency` 回填、陈旧行被删
  (`synced_at_ms` 早于本次运行的行消失)。
- **T5** 无权限 → `syncNow()` 返回 0 **且**镜像被清空(D13)。
- **T6** `observePagedBySortKey` 的四级排序在窗口边界稳定:两页之间不重复、不漏行
  (Room in-memory;`ContactsPagingSourceTest` 的既有形状可借)。
- **T7** `contactLetterAnchors()`:`contactIndex` 正确(3 行 A/A/B → 两条 anchor,B 的 index=2);
  全库空 → 空列表;搜索态返回空(D10)。
- **T8** `allContactsPaged()` 换源后**签名与语义不变**:PT-3 的链路测试(经 `cachedIn` 收集到页)。
- **T9** UI:节头渲染 + testTag 命中(P9:容器 tag 与文本两步断言);frequent 节仍在最上方;
  `all_contacts` 那个节头**不再出现**(W2 的锁)。
- **T10** 既有 `ContactPickerScreenSmokeTest` / `ContactPickerViewModelTest` /
  `AddParticipantsPickerTest`:只允许**给 fake 的 `ContactEntry` 补 `sortKey` 默认值**,
  断言一条不许放宽。交付报告把这三个文件的 diff 单独列出。
- **T11** `syncer.registerObserver()` 幂等(调两次不重复注册)。**PT-4** 量不到通知就登记不可证。
- **T12** 变异检验(C 专用,不入交付):把 D6 的 `removePrefix("'")` 去掉,T1 必须红;
  把四级排序的 `phone_number` 去掉,T6 必须红。两次都跑并贴前后 sha256。

**11.5 探针读数表**(交付时填,探针删):PT-1 / PT-2 / PT-3 / PT-4 各一行,写"命令 + 读数 + 结论"。
PT-1 若把中文全部归 `#`,**照实写进 §12 白名单并登记 ⑥/后续票**:拼音排序需要
`Collator`(ICU)或 CP2 的拼音列,那是独立裁决。

---

## 11. 门禁（逐条贴命令与退出码；不接管道）

- **G1** `:core:domain` 零 Android import:`git grep -n --untracked -e "import android." -e "import androidx." -- core/domain/src/main/kotlin/dev/bipinnatus/messaging/core/domain/ContactSection.kt` → **exit 1**(Q1)。
- **G2** 表名单处真相:`git grep -n --untracked -F "contact_mirror" -- core/data/src/main -- ':!*/ContactMirrorEntity.kt'` → 只允许 `BugleDatabase.kt` 的 MIGRATION 命中。写法上把门定成"命中数 == 1 文件"(贴 `--name-only` 的文件数,不接管道)。
- **G3** 三处成对:`git grep -n --untracked -e "version = 5," -e "MIGRATION_4_5" -- core/data/src/main` → **两个都得命中**(exit 0);单独查 `version = 4,` 在本票交付后 **exit 1**。
- **G4** schema 已提交:`git ls-files --error-unmatch core/data/schemas/dev.bipinnatus.messaging.core.data.BugleDatabase/5.json` → **exit 0**(Q3)。
- **G5** 选人屏零裸 dp:`git grep -n --untracked -E "\b[0-9]+\.dp" -- feature/contactpicker/src/main` → **exit 1**(P1 + §8 的收敛;`height(60.dp)` 两处是本票删除对象)。
- **G6** provider 直查只在两处:`git grep -n --untracked -l -e "contentResolver.query" -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/contacts` → 文件集合 **恰好 = {ContactsContractContactRepository.kt(遗留搜索路径), ContactsMirrorSyncer.kt}**。镜像落地后 repository 里那条全量查询若变成第三条,门红。
- **G7** 既有分页常量不许漂:`git grep -n --untracked -F "jumpThreshold = 5 * PAGE_SIZE," -- core/data/src/main` → 仍 **exit 0**(E5;本票若把它删了就是越界)。
- **G8** 净室:`git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'` → **exit 1**。**永不 `-- .`**。
  pathspec **必须含仓库根 `src/` `res/` `assets/`**:那三棵树经 `app/build.gradle.kts` 的
  `java.srcDirs("../src")` / `res.srcDirs("../res")` 编进 `:app`,窄写法的零命中是**空跑**
  (README「门禁写法约定」里"**全仓**必须含仓库根 `src/` `res/` `assets/`"那条)。
- **G9** 镜像不是发送路径输入:`git grep -n --untracked -e "ContactsMirrorSyncer" -e "contact_mirror" -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/sync` → **exit 1**(§0 与 Q6 的锁)。

真跑:`./gradlew :core:data:testDebugUnitTest :feature:contactpicker:testDebugUnitTest`
再单独 `./gradlew assembleDebug`。

---

## 12. 预期行为/视觉变更白名单

| # | 变更 | 依据 |
|---|---|---|
| W1 | all 节从"一个节头 + 一整列"变成"A/B/C…/# 多节头" | D14 |
| W2 | `all_contacts` 那个节头**不再画**(被字母节头取代);`frequent_contacts` 节头不变 | D14,E4 |
| W3 | 联系人数据新鲜度从"每次实时查 provider"变成"镜像 + 三触发点",理论上存在"刚改的联系人晚一拍"的窗口 | D3/D4,**这是本票换来的代价,显式记账** |
| W4 | 常联系人顺序来源仍是 STREQUENT 的 frequency,但**取值时刻**变成上次同步 | D12,E11 |
| W5 | 中文/非 ASCII 首字符的联系人在 PT-1 量出结果之前**默认归 `#`**(观感:很多人挤在一节) | D6,PT-1 |
| W6 | 无权限时选人页列表为空(与现网同形,但清空镜像是新增副作用) | D13 |

---

## 13. 明确不做 + 后续登记

### 13.1 依赖面：**零新增依赖**

work-runtime(`work = "2.12.0"`,已在 `:core:data`)、Room、paging、compose 全在手。
`ContactsMirrorSyncer` 需要的 `ContentObserver` 属 `android.database`,framework 自带。

### 13.2 登记

- **R-1** ④b 的字母条消费本票 `contactLetterAnchors()`,**本票不画它**。
- **R-2** chiptextfield 与 ⑤ `ChatChipRow` 的 chip 真相合并:属独立裁决(⑤ §13.2 R-2 同一笔)。
- **R-3** `ParticipantRefresher` 改读镜像:等镜像被证明稳定之后;届时 sync 写侧多一个输入源,
  需要单独裁决 Q6/§0 那条禁令是否解除。
- **R-4** 工作资料/企业联系人分组(`isEnterpriseContactId` 仅在 legacy 绞杀区)不做。
- **R-5** `MessagingBubble.placeholderRowHeight = 56.dp` 与本票 `60.dp` 的统一。
- **R-6** sticky 节头、按字母搜索跳转、拼音排序(Collator/ICU)——PT-1 的下游。
- **R-7** 镜像的**隐私声明**:镜像落的是本机 Room,不出设备;若产品要"不留联系人副本"的
  开关,那是独立票。

---

## 14. Inspiration (clean-room)

本票借鉴的是**结构**:通讯录先镜像到本机再供 UI 消费,名单按首字母分节,索引目标以
「字母 → 节内首行序号」的数据形式对外暴露,而字母条本身是另一层的独立组件。
实现全部走本仓已在位的 Room(`@Entity`/`@Upsert`/`PagingSource`)、androidx.paging 与
`androidx.work` 公开 API;分桶规则(D6)与四级排序键是**本仓自己的算术**,
`sort_key_primary` / `STREQUENT` 等列名来自 Android framework 的 `ContactsContract` 公开契约,
不是上游实现的知识。未复制、未移植、未改名引用上游 Stream Chat Android 的任何源码、类名、
函数名、资源名、字符串字面量或包名。
