# u10 — 自定义拦截规则:验证码规则库 + 垃圾自定义规则 + 发件人白/黑名单

**状态:实现完成(2026-11-29 开工;2026-12-04 发件人归一化收尾,见 §5)。**
前置:u9 T1-T4 + 补充交付(936d5f15)。
**来源 = 2026-11-22 真机反馈轮烤问共识**(全文裁定见 u9 票面 §9 补充交付段):
用户追加四块缺失能力(验证码自定义规则/垃圾自定义正则/ML 反馈/误报修正),烤问
拆票裁定 = u10 承载**自定义规则 + 发件人白/黑**(用户数据面),u11 承载 ML 反馈 +
误报数据回流(触发 = 用户明说);调试工具(D1 分析预览)已随 u9 补充交付落地。

## 0. 用户裁定(烤问原文归纳)

1. **验证码规则**:SmsCodeHelper 先例形——**关键词 + 候选正则**成对,自定义规则库
   先试、内置通用管线 fallback;**规则可带可选发件人串**(空 = 任意发件人)。
2. **垃圾规则**:**关键词或正则 + 强/弱档**(强=单发即拦、弱=双发才拦),与内置词表
   **同一条计分管线合并计分**;负规则(豁免词)后置,真机需要再补。
3. **发件人白/黑名单**:白 = 垃圾箱翻案确认框**手动勾选**「该发件人今后不再拦」;
   黑 = 会话浮层「标为垃圾」确认框**手动勾选**(默认不勾——防误伤,用户裁定原文
   「发件人黑为用户需要手动勾选的选项」);判定:白 > 黑(白命中压过一切判定);
   白命中 → intercepted=0 强制;黑命中 → intercepted=1 强制(无论引擎 verdict)。
4. **交互**:全局「拦截规则」屏(非 per-sub——个人习惯不是卡特征)+ 列表编辑
   (增/删;不做行内编辑);存储 Room 新表。
5. **标为垃圾入口**:会话屏消息浮层(u8 五动作)加第六条「标为垃圾」(**仅入向**;
   出向消息无垃圾语义),确认框带勾选;发现场景在会话里(刚收到就看到)。

## 1. 设计

### 1.1 数据面(v5→v6 migration,三张新表)

```
intercept_code_rules   (_id PK, keyword TEXT, candidate_regex TEXT, sender_pattern TEXT NULL)
intercept_spam_rules   (_id PK, pattern TEXT, is_regex INTEGER, weight INTEGER)
intercept_sender_rules (_id PK, destination TEXT UNIQUE, allow INTEGER)
```

- 发件人规则键 = **归一化地址**(E164 或解析不了的原串;写路径与读路径同法归一
  ——格式变体 +86 前缀/空白/横线/Unicode 数字等价,§5 收尾)。
- `is_regex` 区分关键词/正则形态;`weight` ∈ {1,2}(强弱档,与内置同语义)。
- 删除消息时 sender_rules 不级联(独立维度)。

### 1.2 域契约(:core:domain,读写分家)

```
CustomCodeRule(id, keyword, candidateRegex, senderPattern?)
CustomSpamRule(id, pattern, isRegex, weight)
SenderVerdict { ALLOW, DENY }

InterceptRulesSource(读面,同步缓存):
  codeRules(): List<CustomCodeRule>
  spamRules(): List<CustomSpamRule>
  senderVerdict(destination: String): SenderVerdict   // 无记录 = NEUTRAL(默认值语义)

InterceptRuleRepository(写面 + 活流):
  observeCodeRules() / observeSpamRules() / observeSenderRules()
  addCodeRule / removeCodeRule / addSpamRule / removeSpamRule
  setSenderRule(destination, allow) / removeSenderRule(destination)
```

缓存(:core:data `InterceptRulesCache` @Singleton):三流收集 → @Volatile 快照;
实现 `InterceptRulesSource`;写路径同步刷缓存(用户刚加的规则下条短信即生效)。

### 1.3 分析器接线(:core:analysis;默认空 = 现行为不变)

- `VerificationCodeExtractor(+customRules: () -> List<CustomCodeRule> = { emptyList() })`:
  自定义规则**先试**(发件人匹配 + 关键词命中 → 用 candidateRegex 提取,首个命中即
  返回),不中再走内置关键词门管线(SmsCodeHelper 语义)。
- `SpamRulesEngine(+customSpamRules: () -> List<CustomSpamRule> = { emptyList() })`:
  自定义与内置**合并计分**(自定义词条 hits 记 `自定义:<pattern>×w`,与内置词条同
  阈值裁决)。
- `AnalysisModule` 装配注入 `InterceptRulesSource`(:core:domain 接口,:core:data
  DataModule 绑定缓存实现;Hilt SingletonComponent 聚合)。

### 1.4 门禁 sender 白黑(:core:data ReceiveSmsUseCase)

- 构造注入 `InterceptRulesSource`;`analyzeForGate` 后判定:
  `ALLOW → isSpam 强制 false`;`DENY → isSpam 强制 true`(**白优先于黑**);
  NEUTRAL → 引擎 verdict 照旧。per-sub 开关只门禁**引擎判定**,白/黑是用户意志
  直接覆盖(开关关时黑名单仍拦——用户手动拉黑是显式意志,高于开关)。
- 接收链 RingLog 补 senderVerdict 段。

### 1.5 动作面

- **垃圾箱翻案确认框**(SpamboxScreen):「不是垃圾」→ AlertDialog + 勾选「同时
  放行该发件人(白名单)」→ `markNotSpam(messageId, allowSender)`(仓库事务内
  setSenderRule(allow) when 勾选;senderDestination 取自行数据)。
- **会话浮层第六动作「标为垃圾」**(ConversationScreen,仅入向):确认框 + 勾选
  「同时拉黑该发件人」(默认不勾)→ `markAsSpam(messageId, blockSender)`:
  事务内 insertAnalysis(SPAM, intercepted=1)(该消息可能无 analysis 行——REPLACE
  幂等)+ 可选 sender DENY;标垃圾后消息经排除谓词从会话流消失(= 移入垃圾箱语义)。
- **「拦截规则」屏**(:feature:settings 新 InterceptRulesScreen + VM;:app 新
  InterceptRulesActivity 壳,PerSubscriptionSettingsActivity 同款直挂形态;设置
  hub 加入口行):三 section(验证码规则/垃圾规则/发件人白黑),添加表单 + 删除,
  发件人白黑可删(不可在此新增——白黑由翻案/标记动作产生)。

## 2. 改动面

- `core/domain`:契约五件(两模型/Source/Repository/SenderVerdict)。
- `core/data`:三表实体 + v6 migration + DAO + 缓存 + 仓库实现;ReceiveSmsUseCase
  门禁 sender 判定;SpamboxRepository markAsSpam/markNotSpam(allowSender)。
- `core/analysis`:两引擎 +customRules 参数与合并逻辑;AnalysisModule 装配。
- `feature/settings`:拦截规则屏 + VM + strings;设置 hub 入口。
- `app`:InterceptRulesActivity 壳 + UIIntents 入口;DebugEntryPoint 类似装配。
- `feature/spambox`:翻案确认框(勾选)。
- `feature/conversation`:浮层第六动作 + 确认框;VM 接 SpamboxRepository。

## 3. 测试

- 引擎:自定义验证码规则先试(发件人限定/不限)、自定义垃圾规则合并计分(强弱/
  正则形态)、负例(不命中不改判定)。
- 门禁:sender ALLOW 压 SPAM / DENY 压 CLEAN / NEUTRAL 照旧(ReceiveSmsUseCaseTest
  扩 fake source);白优先于黑。
- 仓库:CRUD + 缓存刷新 + markAsSpam(无 analysis 行消息 → 行落 intercepted=1)。
- 屏:拦截规则屏冒烟(添加/删除/列表)、垃圾箱确认框勾选路由。

## 4. 登记

- 负规则(豁免词)后置(真机需要再补;数据面/计分形态届时另裁)。
- u11(ML 反馈/误报回流)不在本票。

## 5. 后置收尾:发件人归一化匹配(2026-12-04)

**动因**:§4 原登记「原始串精确匹配,格式变体(+86 前缀差异)会失效」——真机
场景同发件人不同形态即白/黑失效,属判定正确性缺口,先行落地;负规则仍按真机
需求后置。

**实现**:
- `SyncPhoneCodec` 伴生新增 `canonicalForMatching`(系统 locale 国别 parse →
  E164;解析失败/短号/字母发件人/email 原串返回);`validE164` 上收伴生共用。
- `:core:data` `intercept/InterceptSenderNormalizer.kt`:`normalizeSenderDestination`
  (Unicode 数字 → ASCII 后归一;纯函数) + `interceptSenderRuleMap`(归一化键
  合并,**白优先显式落实**——收尾前落库的原始串行与新归一化行可跨形态重复,
  UNIQUE 索引覆盖不了)。
- 写路径三处归一:`RoomSpamboxRepository` 白/黑落点 ×2、`InterceptRuleRepositoryImpl
  .setSenderRule`;`removeSenderRule` 双形态删除(原始串 + 归一化,规则屏展示值
  可删)。
- 读路径:`InterceptRulesCache.senderVerdict` 入参归一 + 快照键归一(旧行不改写
  仍可命中);门禁/分析器零改。

**测试**:`InterceptSenderNormalizerTest`(变体等价/不可解析透传/白优先)、
`InterceptRulesCacheTest`(读面变体命中 + 跨形态白优先)、
`InterceptRuleRepositoryImplTest`(写归一 + 双形态删)、`RoomSpamboxRepositoryTest`
(+2:白/黑落点归一化端到端)。四类合计 22 测(新增 12)全绿。

**残留**:系统 locale 非常规号码(短号)不归一——同形态两侧仍精确匹配,属既定
边界;发件人规则库跨形态重复行的 UI 归并(同发现人两行展示)不做,匹配面已
白优先。

## 6. 两域总开关 + 已拦截屏重设计收尾(2026-12-13,worktree ticket/spam-filter)

**动因**:已拦截屏重设计(骨架/错误/搜索/分档/多选/批量,SpamboxUiState)与两域
总开关键(custom_intercept_rules_enabled / custom_code_rules_enabled)已落一半但
未接通:Entries 绑定停在旧签名、测试停在旧形态、开关无 UI 入口。本批接通收尾。

**实现**:
- 总开关域契约在 `:core:domain` SettingsRepository(observe/set ×2,仿 swipe
  先例);`:app` DataStoreSettingsRepositoryImpl 转发 DataStore(新键无 legacy
  镜像);拦截规则屏两 section 顶部加开关行(复用内部化 SwitchRow)。
- InterceptRulesCache 按开关过滤三流快照;**名单与垃圾规则必须独立协程收集**
  ——初版同协程顺序收集时 combine(spamFlow) 永不返回,名单流被饿死(rev.2
  自查修正,已加回归用例)。
- SpamboxEntries 补齐 13 回调绑定;SpamboxScreenTest 改吃 SpamboxUiState,
  删除链路因新行更高改单行用例(双行第二行删除钮落小窗可视区外,performClick
  按语义中心真实触摸被裁)。
- 已拦截屏清理:裸 dp 全令牌化、顶栏空转搜索图标撤除(搜索常驻内容区)、
  单条/批量删除确认后补 snackbar 反馈(文案资源既有)。
- SpamMessage 补 verdict/score/source 观测字段(AnalysisDao 同步透出),
  行面 TierChip/ScoreChip/ConfidenceBar 呈现。

**测试**:InterceptRulesCacheTest +2(整类转 Robolectric 以跑真 DataStore)、
spambox 4/4、settings/conversationlist 替身随接口扩容补齐;detekt 全绿、
assembleDebug 成功。真机复测(开关切换即时性/已拦截屏交互)待装机。

**残留登记**:T5 异步 tag 腿(u9 §3.6)、负规则(u10 §4)、D1 模型状态卡(u11 §4)
仍按原票后置,各建新票,不在本批。
