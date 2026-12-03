# u11 — ML 反馈:误报数据回流 + 在线自适应模型(spamSource=MODEL 激活)

**状态:实现完成(2026-12-04 审查处置 rev.1)。** 前置:u9(分析管线/intercepted 位)+ u10
(自定义规则/白黑名单)已落地。**来源 = 2026-11-22 烤问共识**:拆票裁定
「u11 = 误报修正 + ML 反馈(依赖翻案数据积累)」——翻案/标垃圾动作自 u9/u10 上线
以来已在 `message_analysis` 积累判定面,本票把积累的**修正数据回流成模型**。

## 0. 范围与边界

**做**:误报/漏报修正事件(垃圾箱「不是垃圾」、会话「标为垃圾」)回流为训练样本;
**在线自适应模型**(纯 Kotlin 哈希 n-gram + 逻辑回归 SGD,零新依赖)在门禁中作为
第三判定源激活(`SpamSource.MODEL`——u9 预留的接口位自此有消费者);反馈事件落表
(审计 + 未来 T6 离线训练的语料)。

**不做**(登记):
- T6 离线训练/LiteRT(模型面另票;本票的在线模型与它互为补充);
- 反馈事件的重放/重置工具(表先积累,D1 卡片后置);
- 负规则/发件人归一化(u10 §4 已登记)。

## 1. 设计

### 1.1 反馈事件表(v6→v7,单张新表)

```
analysis_feedback (_id PK, message_id INTEGER, event TEXT,
                   previous_verdict TEXT, created_at INTEGER)
```

- `event` ∈ {FLIP_TO_CLEAN(垃圾箱翻案)/ MARK_SPAM(会话标垃圾)};
- `previous_verdict` = 动作前该消息的 verdict(翻案恒 SPAM;标垃圾可为 null/CLEAN);
- 写入与翻案/标垃圾**同事务**(原子);不做消息正文落表(训练时按 message_id
  JOIN messages/parts 现取,不复制正文)。

### 1.2 训练接线(:core:data → :core:domain 训练缝)

- 域接口 `SpamFeedbackTrainer`:`fun train(body: String, isSpam: Boolean)`
  (:core:analysis 的模型单例实现——:core:data 经域接口消费,依赖方向不变)。
- 标签规则:
  - 翻案(FLIP_TO_CLEAN):仅当动作前 verdict = SPAM 才训练 `(body, isSpam=false)`
    ——翻案是对「文本判垃圾」的否定,是最有价值的误报样本;
  - 标垃圾(MARK_SPAM):训练 `(body, isSpam=true)`;幂等守卫——已是 SPAM+intercepted=1
    的行重复标 = 不重复训练;
  - 无正文(纯附件)跳过训练。
- 正文取数:AnalysisDao 单消息文本聚合(同 observeSpamRows 的 group_concat 形),
  仓库层 `concatenatedPartsToText` 解码。

### 1.3 在线自适应模型(:core:analysis,`AdaptiveSpamModel`)

- 特征 = 正文化小写后的**字符 2-gram + 3-gram**,哈希到 4096 桶(存在性特征,
  CJK 友好,零分词依赖);**逻辑回归**,SGD 单步更新(lr=0.1,权重幅值帽 8f);
- 持久化 = 稀疏文本序列化(bytes 经 [AdaptiveModelStore],:core:data filesDir
  实现),加载失败/损坏 → 空模型重来(失败安全,模型永不成为丢短信原因);
- **贡献门槛**:trainedCount ≥ 10 才产出分数(冷启动噪声挡板);阈值 0.9(高精度
  起步——模型只捕规则漏网的,不许推翻规则判定)。

### 1.4 门禁晋升规则(:core:analysis SmsContentAnalyzerImpl)

```
verdict:码守卫 > 规则 SPAM > 模型 SPAM(仅当规则 CLEAN) > CLEAN
source: 规则 SPAM → RULES;模型晋升 → MODEL(接口位激活);否则 NONE
score:  max(规则归一分, 模型分)
```

- UNKNOWN(超时/异常)不被模型晋升(失败安全);
- 发件人白/黑裁决在 use case 门禁层,u11 不动(模型在门禁上游的 verdict 面)。

## 2. 改动面

- `core/domain`:`SpamFeedbackTrainer`(训练缝)/ `AdaptiveModelStore`(bytes 持久化缝)。
- `core/analysis`:`AdaptiveSpamModel`(@Singleton,模型 + 序列化 + 训练);
  SmsContentAnalyzerImpl +modelScore 缝与晋升逻辑;AnalysisModule 装配(store 注入,
  模型单例,SpamFeedbackTrainer 绑定)。
- `core/data`:`AnalysisFeedbackEntity` + v7 migration + DAO(feedback 插入/单消息
  正文查询);`AdaptiveModelStoreImpl`(filesDir);RoomSpamboxRepository(反馈落表 +
  trainer 接线);DataModule 绑定。
- 测试:模型单测(训练/预测/序列化往返/冷启动)、分析器晋升用例(模型晋升 CLEAN→
  SPAM,source=MODEL)、仓库接线用例(trainer 收到样本/反馈行落库)。

## 3. 观测

- RingLog `MODEL` 行(训练事件:`train event=… label=… trainedCount=…`,仓库层
  落——RingLog 在 :core:data,:core:analysis 依赖方向不可达,经训练缝返回值回传
  trainedCount)与分析行 `source=MODEL`(接收链既有 ANALYZE 行已带 source,零改)。

## 4. 登记

- D1 模型状态卡片(trainedCount/updatedAt)后置;
- 反馈重放/重置工具后置(表已积累);
- T6 离线训练/LiteRT 与本票在线模型互补,不互斥。

## 5. 审查处置(rev.1,2026-12-04;双轴审查,子代理不可用改内联)

1. **[P2·票面] RingLog MODEL 训练事件行缺失** → `SpamFeedbackTrainer.train`
   返回更新后 trainedCount(域缝签名微改,两个替身随动),仓库层事务外落
   `MODEL train event=… label=… trainedCount=…` 行(§3 落地)。
2. **[P2·域契约] train 在 withTransaction 内调用** → 违背 SpamFeedbackTrainer
   KDoc「事务之外调用」(文件持久化拖长锁窗;回滚产生幽灵训练)。移到事务后
   顺序腿:事务成功才训练 + 异常兜底不变——副作用 = 回滚不再训练(更正确的
   一致性方向)。
3. **[P3] 模型内积循环重复**(score 与训练概率各写一份)→ 提取 `logit()`;
   `learningRate` 别名直用常量;序列化注释乱文修正。
4. **[P3] 测试死代码** → AdaptiveSpamModelTest 尾部未引用 ThresholdHelper 移除;
   RecordingTrainer KDoc 误标 u10 归位。
5. **[编译债] ReceiveSmsTestHarness 未随 analyzer 装配签名加 model 参** →
   真模型 + 内存空 store(冷启动挡板 score 恒 null,特征测试零行为差)。
