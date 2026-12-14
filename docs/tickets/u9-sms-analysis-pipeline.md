# u9 — 短信接收分析流水线:验证码提取 + 垃圾按条隔离(垃圾箱)+ 异步打标

**状态:T1-T4 已实现(2026-11-22,commit 247a8ad7/f467a309 → b4547df7 → 1520f673 →
732f480c → 68ff7d57 → T4c);T5(异步 tag 腿)与 T6(ML 适配器)按票面登记后置,
`tags` 列/`spamSource=MODEL` 接口位已预留。** 用户三裁定:
①垃圾按**单条短信**判定、独立垃圾箱屏(blocked 是会话黑名单,垃圾可能来自正常发件人的
营销短信,会话级屏蔽会误伤正常消息);②实现**参考网上已有项目**(登记见 §2,许可证
约束硬性);③拦截开关 **per-subscription**(每卡规则/意愿可能不同)。

## 0. 需求与硬约束

接收后三能力:**验证码提取**(通知带「复制验证码」动作)、**垃圾判定+拦截**、
**内容归类打 tag**。两条时间约束各有一个精确落点:

1. 「垃圾拦截在通知弹出后再拦 = 无意义」→ 垃圾判定是 `notifyReceiveHandled` 之前的
   **同步门禁**;
2. 「通知上要有复制验证码按钮」→ 验证码在通知构建(`updateMessages` 读库)**之前**
   持久化且可查;
3. tag 归类无实时约束 → 唯一可异步的腿。

## 1. 现状链路事实(设计锚点)

```
SmsReceiver.deliverSmsMessages (app/.../receiver/SmsReceiver.kt:164)
  └─ ReceiveOpsDirect.receiveSmsAsync(单线程执行器,主线程已脱身)
       └─ ReceiveSmsAccess.receiveSms(core/data/di/ReceiveSmsAccess.kt:39)   ← 缝
            └─ ReceiveSmsUseCase.receive(同步编排,runBlocking 收口)
                 ├─ 地址归一 / threadId / blocked 判定 / 会话 get-or-create
                 ├─ telephony insert + Room 单事务(消息+part+元数据+toast)
                 └─ legacy.notifyReceiveHandled(app/.../LegacySmsReceiveModule.kt:57)
                      └─ GlobalScope(IO) { notifier.updateMessages / updateErrors }
```

- **通知行集唯一来源** = `NotificationDao.unreadMessages`(core/data/.../dao/NotificationDao.kt:25-38);
  `MessagingNotifier` 全部重建路径汇进这一个查询。该查询**不排除 archived/blocked**
  (blocked 短信今天走静默渠道但通知仍在 shade)——垃圾拦截必须有显式排除,归档不构成拦截。
- **仅接收时 gate 一次不够**:任何后续 `updateMessages(null)` 全量重建(发送完成、
  mark-read 等十余触发点)都会把垃圾行重新弹出 → 持久排除必须落在查询面。
- **动作区先例**:`postConversationNotification` 快捷回复 = `NotificationCompat.Action +
  RemoteInput`(app/.../MessagingNotifierImpl.kt:361-384),复制验证码动作平行加。
- **会话列表 face 是写侧去规范化**:`conversation_list_view` 的 sort_timestamp /
  latest_message_id / snippet_text 来自 `conversations` 表列,由
  `SyncConversationOrchestrator.updateConversationMetadataInTransaction` 逐消息推进;
  视图 SQL 是 legacy 逐字节还原、SchemaParityTest 字节级比对锁死
  (core/data/.../db/LegacySchemaSql.kt)→ **垃圾排除的正确杠杆在写侧(跳过推进),
  不改视图 SQL**。
- **per-sub 设置已有结构**:`SettingsRepository.getSubscriptionSettings(subId)` +
  `PerSubscriptionSettingsViewModel`(feature/settings/.../SettingsViewModels.kt:81),
  开关落此;receive 链读开关走仓库内存缓存(不得在接收线程做磁盘 IO)。

## 2. 参考项目登记(裁定②;许可证约束硬性)

| 项目 | 许可证 | 用法 |
|---|---|---|
| [zhidao8/SmsCodeHelper](https://github.com/zhidao8/SmsCodeHelper) | **Apache-2.0** | **验证码规则包主参考,词表/正则/打分可合法移植(保留版权声明,Apache-2.0 NOTICE 义务)**:默认中文触发词组(`验证/校验/动态/认证/激活…` × `码/code/密码` 组合式 + 繁体/英文变体)、候选形态正则**自带守卫**(lookbehind 排除 联通/尾号/金额/支付/末四位 前缀,lookahead 排除 年/账 后缀;alnum 分支以短语 lookbehind 锚定)、**多候选取优打分**(前缀含触发字 +1 / 含「码·code·密码」+2 / 含字母 +1 / 纯数字排除"当前年份±1")、服务商 `【…】` 提取、快递取件码独立分支、**用户自定义规则库(DB 数据驱动,`SmsCodeRegex`+Dao)先例**——后者登记为本票范围外的扩展位 |
| [jd1378/otphelper](https://github.com/jd1378/otphelper) | **AGPL-3.0** | **只参考管线形状,代码与词表一律不搬**(AGPL 污染):敏感短语先行 → 候选形态(≥4 位,允许连字符/空格分隔)→ 归一化(去空格连字符、数字形归一)→ skip 短语挡金额;与 SmsCodeHelper 互相印证管线形状 |
| [Xetera/sms-regex](https://github.com/Xetera/sms-regex) | **无许可证** | 只参考"OTP 上下文正则库"的形态 |
| [qiwihui/SMSFilters](https://github.com/qiwihui/SMSFilters) | **MIT** | 中文垃圾短信 ML 过滤(iOS):`model/` 目录 Jupyter 训练链(特征工程 + 经典模型)= **T6 ML 适配器的训练参考**(MIT 可借);App 侧关键词/号码黑白名单 = 用户规则面先例 |
| [chenhangjun/Spam_SMS_Classify](https://github.com/chenhangjun/Spam_SMS_Classify) | **无许可证** | 中文文本分类 NLP(Python)——**仅参考方法路线**,代码与词表不搬 |
| [Cypher-Z/FBS_SMS_Dataset](https://github.com/Cypher-Z/FBS_SMS_Dataset) | **无许可证** | 伪基站真实垃圾短信 1.4 万条、14 类人工标注——**仅作离线训练参考(不入库、不随包分发)**;14 类标签同时充当 tag 归类分类学的起点 |
| [UCI SMS Spam Collection](https://archive.ics.uci.edu/dataset/228/sms+spam+collection) | 公开数据集 | 英文基线,离线训练参考 |

衍生结论:**验证码规则包以 SmsCodeHelper(Apache-2.0)为移植基准**(词表 + 守卫 + 取优
打分随行,文件头保留 Apache-2.0 版权声明;otphelper 的归一化步骤作形状补充);
**垃圾 ML 选型** = 规则包起步,ML 适配器留缝,模型离线训练(训练链参考 SMSFilters 的
Notebook 面,数据集参考 FBS),推理运行时首选纯 Kotlin(零依赖 <1ms),LiteRT 留作
第二适配器。

## 3. 设计

### 3.1 深模块:`SmsContentAnalyzer`(缝在 :core:domain)

```kotlin
// :core:domain(纯 Kotlin,模型无关)
data class MessageAnalysis(
    val spamVerdict: SpamVerdict,      // UNKNOWN / CLEAN / SPAM
    val spamScore: Float,              // 0..1,观测用
    val spamSource: SpamSource,        // NONE / RULES / MODEL
    val verificationCode: String?,     // null = 未检出
)
interface SmsContentAnalyzer {
    suspend fun analyze(sender: String, body: String, subId: Int): MessageAnalysis
}
```

- 接口即测试面:receive 特征测试 / 通知排除 / 垃圾箱 / 复制动作全部经此喂 fake。
- 实现 = **:core:analysis**(新 android library):规则包(词表/守卫/取优打分移植自
  SmsCodeHelper,Apache-2.0 版权声明随行)+ 快模型位 + 预热
  (`BugleApplication` 启动排水链挂后台模型加载,进程死后首条短信不吃冷加载惊刺)+
  超时门(`withTimeout(100ms)` 硬顶)。自带 Hilt 绑定(messaging.hilt 约定)。
- 两条范围裁定(延迟倒推):**门禁不查库**(只看文本+地址;发送方历史垃圾率等进不了
  预算);**垃圾不做异步复核**(通知已弹,复核对垃圾无意义;重模型只服务 tag 腿)。
- 失败策略:分析器任何异常/超时 → `UNKNOWN` → 短信照落、通知照发、无 code。
  分析层永远不能成为丢短信/丢通知的原因。
- 延迟预算:规则正则 <1ms;纯 Kotlin 线性模型 <1ms;LiteRT 小模型热态 5-15ms;
  相对链上既有的多次 DB 往返可忽略。验证码提取与垃圾判定同趟扫描共享特征,零额外延迟。

### 3.2 接入点与门禁路径(:core:data)

`ReceiveSmsUseCase.receive` 链头(地址归一后)分析,结果与消息行写进**同一个 Room 事务**:

- per-sub 开关(`spamFilterEnabled`,见 §3.5)**关** → 跳过分析全程,消息行为与今天逐字节一致;
- **SPAM** → 消息+part+analysis 行照落,但:
  1. **跳过** `updateConversationMetadataInTransaction` 整块(排序时间戳/latest_message_id/
     snippet/auto-switch/self-id 广播都不动——垃圾不得触碰会话状态;垃圾首条创建的会话
     因 sort_timestamp 保持 0 而天然不出现在列表);
  2. **不调** `legacy.notifyReceiveHandled`(接收门禁);
  3. toast 播报同步跳过;
  4. 行面 seen=1(系统已处置)/ read=0(用户未读,垃圾箱未读标记用);
  5. **telephony 收件箱照插**(系统底账不变,sync 复合同 URI 不重复落库,判定随 analysis 行存续)。
- 非 SPAM → 流程与今天一致,analysis 行额外携带 verificationCode 供通知面消费。

### 3.3 数据面:`message_analysis` 侧表

不动 `MessageEntity` 列面;侧表 1:1 挂 `messages._id`(PK),Room migration 升版本。
列:`spam_verdict` / `spam_score` / `spam_source` / `verification_code` /
`tags`(JSON,异步腿补写)/ `latency_us` / `analyzed_at`。

### 3.4 排除面与消费面(按条隔离的完整清单)

| 读 face | 处理 |
|---|---|
| `NotificationDao.unreadMessages` | `LEFT JOIN message_analysis`,`WHERE` 排除 SPAM 行;行集增 `verificationCode` 列 |
| `ConversationDao.observeMessageRows` / `pagingMessageRows` / `readMessageStreamOrderRows` | **三处同谓词**过滤 SPAM(U7-b 锚定位换算与分页必须同一条全序,漏一处即锚错位) |
| 会话列表 face | 零改动——写侧跳过推进(§3.2)保证垃圾永不成为 latest message,预览/排序/未读徽标天然不受污染 |
| U7 搜索 | 保持全量可搜(垃圾可被搜到属预期,跳转呈现问题留观察) |

**垃圾箱(:feature:spambox,新 feature 模块,Nav3 destination)**:隔离消息列表
(发送者/时间/摘要)+ 「不是垃圾」(翻案 CLEAN + 补推会话元数据 via 既有 orchestrator
API)+ 删除;入口挂会话列表屏菜单。:app 装配 Nav3 目的地(feature 只依赖 :core:*)。

### 3.5 通知面与设置面

- 复制验证码:`MessagingNotifierImpl.postConversationNotification` latest 行有 code →
  加「复制验证码」action(PendingIntent broadcast → :app `SmsCodeCopyReceiver` →
  `ClipboardManager.setPrimaryClip` + 取消自身通知;Android 10+ 后台剪贴板限制的是读,
  写不受影响)。折叠态动作 = 快捷回复 + 本条,展示无压力。
- per-sub 开关:`SettingsRepository` 增 `getSubscriptionSettings` 字段
  `spamFilterEnabled`(默认开,见 §6 裁定 5)+ per-sub 屏开关项;
  **开关只门禁拦截**,验证码提取不受其门(独立能力,通知增强无害)。

### 3.6 异步 tag 腿

通知落定后 fire-and-forget:深度分类(分类学从 FBS 14 类裁剪)→ UPDATE tags 列;
模型可大、可批量、可失败(失败=tags 空)。tag 的 UI 消费面(列表徽标/搜索过滤)另立票。

## 4. 改动面

- `core/domain`:契约三件(`MessageAnalysis` / `SpamVerdict` / `SmsContentAnalyzer`)。
- `core/analysis`(新模块):规则包、验证码提取器、超时门、预热钩子、Hilt 绑定。
- `core/data`:`message_analysis` 实体 + migration;`ReceiveSmsUseCase` 门禁编排;
  `NotificationDao`/`ConversationDao` 三处排除;垃圾箱读源 DAO/仓库;
  `SettingsRepository` per-sub 字段。
- `app`:`SmsCodeCopyReceiver` + 动作构造;DataModule 装配(分析器绑定经
  :core:analysis 自带 Hilt 模块)。
- `feature/settings`:per-sub 屏开关。
- `feature/spambox`(新模块):垃圾箱屏 + Nav3 目的地;:app 接线入口。

## 5. 测试

- 分析器:纯 JVM 表驱动(中文验证码/国际 alnum 码/金额近邻负例/年份负例/垃圾关键词句式/
  多候选取优——SmsCodeHelper 打分规则的移植裁判);超时门注入 clock。
- receive 链特征测试(ReceiveSmsTestHarness 注入 fake 分析器):SPAM → 元数据不推进/
  notify 不调/toast 跳过/telephony 照插;CLEAN+code → analysis 行在;开关关 → 零分析痕迹。
- 通知面 Robolectric:SPAM 行不进 unreadMessages;code 行动作在场;复制 receiver 真实
  剪贴板断言(Robolectric ShadowClipboardManager)。
- 垃圾箱屏冒烟(slot 模式,空仓桩);「不是垃圾」翻案 → 会话列表重现该消息。
- migration:升版本 + 既有迁移测试模式。

## 6. 偏差申报与登记

1. **W1c 惊讶点 2 翻案(条件化)**:旧 quirk「接收后无条件 self id 广播」对 SPAM 消息
   跳过——垃圾不得触碰会话状态(§3.2),登记为接收面 quirk 的第一处条件化。
2. **接收路径新分支**:SPAM 不调 notifyReceiveHandled——legacy 无此概念,新增行为,
   无 legacy 锚(等价「用户裁定新能力」,同 u8 批量复制/转发先例)。
3. **SchemaParity 不动**:视图 SQL/触发器零改,垃圾隔离全部在写侧门禁 + 查询谓词,
   parity 锁不受影响。
4. 真机复核项沿「intent 实发不测」惯例:端到端延迟读数(RingLog "ANALYZE")、垃圾不弹、
   复制动作真机剪贴板、冷启动首条短信延迟。

## 7. 需用户后续裁定

5. `spamFilterEnabled` 默认值(设计按「默认开」落地,若要「默认关」首装零感,改一行);
6. tag 分类学终版(FBS 14 类裁剪为哪些,消费 UI 未定前可先存后裁)。

## 8. 执行 DAG

```
T1 :core:domain 契约 + :core:analysis 骨架(规则包/验证码提取,纯 JVM 单测)     ──┐
T2 :core:data 门禁接线(侧表+migration+同事务写+写侧跳过+通知/消息流排除+开关)◀──┤ T1
T3 :app 通知面(复制验证码 action+receiver;SPAM 不弹联测)◀── T2                 ──┤
T4 :feature:spambox 垃圾箱屏 + :app Nav3 接线 + per-sub 开关屏 ◀── T2            ──┘
T5 异步 tag 腿 + RingLog 读数面 ◀── T2
T6(后置)ML 适配器:离线训练(训练链参考 SMSFilters Notebook 面,数据集参考 §2)→
   第二 adapter;LiteRT 可选
```

T1-T3 完成即覆盖两条硬约束(拦截持久保证 = T2 查询排除 + 写侧跳过;验证码出口 = T3);
T4 是垃圾箱闭环;T5/T6 纯增量随时可补。

## 9. 完成登记(2026-11-22,T1-T4)

| 任务 | 状态 | commit |
|---|---|---|
| T1 契约 + :core:analysis 规则包 | ✅ 21 测 + detekt 零报 | 247a8ad7 |
| 票面落盘 | ✅ | f467a309 |
| T2 门禁接线 + 全读面排除 + per-sub 开关 | ✅ :core:data/app detekt+测试绿 | b4547df7 |
| T3 通知复制验证码动作 | ✅ 通知器 12/12 + receiver 2/2 | 1520f673 |
| T4a 垃圾箱数据面(域契约/仓库/翻案) | ✅ 4/4 | 732f480c |
| T4b 垃圾箱屏 + Nav3 + 列表入口 | ✅ spambox 3/3 | 68ff7d57 |
| T4c per-sub 开关屏 | ✅ :feature:settings 绿 | (本笔) |
| T5 异步 tag 腿 | ✅ 落地(u15,2026-12-15):FBS 14 类原样词面分类器 + 通知落定后异步写 tags + 垃圾箱主标签徽标;搜索按标签过滤仍另票 | u15 票 |
| T6 ML 适配器 | 部分落地(u13,2026-12-15):离线预训练权重灌入 u11 在线模型(同构 v2,出厂 trainedCount 过门槛直接启用 MODEL 晋升;语料 FBS+80w 仅本地训练不入库);LiteRT/多模型对比仍后置;预热钩子仍不需要(权重为内存稀疏表,冷加载 ≤1ms 量级) | u13 票 |

**落地细化(intercepted 位,§3.3/§3.2 的实施裁定)**:侧表加 `intercepted` 列作为
**门禁语义锚**——排除谓词(通知/消息流三读)与垃圾箱读源都读 intercepted,不读
verdict;verdict 纯观测。解开了票面原文的两处字面冲突:§3.5「开关只门禁拦截,
验证码提取不受其门」+ §3.2「开关关闭 = 与今天逐字节一致」——开关关时**分析照跑**
(验证码照提取、analysis 行照落、verdict 照存观测),intercepted=0(零拦截痕迹,
消息行为与旧链一致,垃圾箱/通知/消息流全不排除)。SPAM 判定行不再有「双处出现/
连坐」歧义。

**T2 惊讶点登记**:resolveReadSeen 的 baseRead 表达式中 `(a ?: false) || b` 的
括号——`a ?: false || b` 会按 `a ?: (false || b)` 解析(elvis 优先级低于 ||),
审核自查修正,无生产影响(测试锁定)。

**code-review 处置(rev.1,2026-11-22)**:Standards 轴零硬违规,四件小修随行
(settings.gradle.kts 新模块注释统一英文;六个新源文件补 AOSP license header;
VerificationCodeExtractor 文件头按 Apache-2.0 §4(a) 显式保留上游 zhidao8/
SmsCodeHelper 许可声明;见 rev.1 窄化)。**Spec 轴两项处置**:
1. §1「receive 链读开关走仓库内存缓存(不得在接收线程做磁盘 IO)」——**窄化
   落实(rev.1)**:投影改直读 `SubscriptionDataStore.getSpamFilter`(键同源
   buglesub_spam_filter;DataStore 进程内首读后缓存,后续读为内存),不经
   SettingsRepository 全量装配(每读携带 MmsConfig carrier 配置读 + PhoneUtils
   副面,接收线程不该重复触碰)。**未做独立缓存类**:与引擎
   deliveryReportsSource 先例同型 runBlocking 形态;真机 ANALYZE 读数(latency_us
   列)若超标再上活流缓存——登记为观测门,非放弃。
2. §3.1 预热钩子 → 后置(见 T6 行)。

**真机复核项(沿「intent 实发不测」惯例,§6.4 原清单)**:端到端 ANALYZE RingLog
读数(verdict/intercepted/score/source/code/latencyUs 六段);垃圾短信不弹通知 +
垃圾箱入口出现 + 「不是垃圾」翻案后会话列表重现;复制验证码按钮端到端(真剪贴板);
per-sub 开关切换后的拦截行为;冷启动首条短信延迟(门禁分析耗时 = ANALYZE 行
latency_us 列)。

**补充交付(2026-11-22 真机反馈轮:验证码复制 ✅;垃圾链路不可观测——缺必命中词
与调试触发器)**:
- **D1 分析预览卡**(烤问裁定):DebugScreen 新卡「u9 分析预览」——独立正文框
  (默认带必命中垃圾示例)直调 :core:analysis 两引擎(SpamRulesEngine +
  VerificationCodeExtractor),显示 verdict/points/score/**命中词条明细(词条×权重)**/
  验证码,不落库不通知。**调试器特权**:直探引擎内部拿 hits(域契约
  MessageAnalysis 不带 hits——观测数据不进门禁);全链注入卡 D1 原有,本轮补
  spamVerdict 回显。
- **SpamEvaluation +hits**(引擎返回命中明细,词表序);**词表盲扩一版**(真机反馈
  补底:赌博变体百家乐/幸运飞艇/北京赛车/PK拾/威尼斯人、放款黑话秒批/黑户/当天
  放款、营销紧迫语限时/手慢无/最后一天/积分清零、发票细分普票/专票等——新增词条
  逐一避开既有测试句字面,SpamRulesEngineTest +3 用例锁定含 hits 序与盲扩命中)。
- 后续(u10,烤问共识):自定义规则票(验证码关键词+正则规则库、垃圾自定义
  强/弱规则与内置同管线、发件人白/黑名单[翻案/标记时手动勾选]、会话浮层「标为
  垃圾」、全局「拦截规则」屏);u11 = ML 反馈 + 误报数据回流(触发 = 用户明说)。

**观察项(非本票引入,后续票处理)**:本轮全量 `test` 间歇红过**两个不同的既有
测试**(SmsCodeCopyReceiverTest「码已取通知取消」残余恰为同 (tag,id) /
Class-0 路由特征测试),单跑与 `--rerun` 稳绿——形态指向**通知腿 fire-and-forget
的跨测试污染**(前序测试的异步 post 晚到,覆盖本测试已执行的 cancel),与本轮
diff 零交集(两测试均不触 D1/词表)。复跑门禁已绿;根因归测试基建债票。
