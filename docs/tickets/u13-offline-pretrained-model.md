# u13 — 离线预训练模型:T6 轻量落地(FBS + 80w 语料 → 出厂权重灌入 AdaptiveSpamModel)

**状态:实现完成(2026-12-15)。** 前置:u9(分析管线,预留 T6 接口位)、u11(在线自适应模型 +
`SpamSource.MODEL` 晋升缝)。用户三裁定(2026-12-15):①移植范围 = **预训练 + 配套接线**
(非完整 T6 正规军:LiteRT/多模型对比不做);②语料 = **FBS + SMSFilters 语料(80w.txt)**;
③上线门槛 = **直接启用晋升**(不走影子观测期)。

## 0. 为什么不原样搬参考项目

登记的参考项目均为词表模型,与现有特征不兼容,只能借方法、不能搬代码/权重:

| 项目 | 许可证 | 形态 | 本票用法 |
|---|---|---|---|
| [qiwihui/SMSFilters](https://github.com/qiwihui/SMSFilters) | MIT | jieba 分词 + TF-IDF + LinearSVC → CoreML;iOS 端 `SpamMessageClassifier.mlmodel` + `words_array/idf.json` | 训练链参考(MIT 可借方法);其语料即 80w.txt(笔记内 wget,见 §2) |
| [chenhangjun/Spam_SMS_Classify](https://github.com/chenhangjun/Spam_SMS_Classify) | 无 | jieba 分词 + 手写多项式 NB(拉普拉斯平滑) | 仅参考方法路线,代码不搬 |
| [Cypher-Z/FBS_SMS_Dataset](https://github.com/Cypher-Z/FBS_SMS_Dataset) | 无(CCS'20) | 14 类人工标注伪基站垃圾短信,已脱敏(DIGIT/CELLPHONE/NAME/PLACE 标记) | **仅本地训练语料,不入库、不随包分发**(权重文件不含原文,见 §3 合规说明) |
| [wandouqiang/RubbishMessage](https://github.com/wandouqiang/RubbishMessage) 80w.txt | 无 | 80 万条(8 万垃圾/72 万正常,三列 id/label/body) | SMSFilters 训练链的实际语料源;仅本地训练,不入库 |

现有缝(`AdaptiveSpamModel`,u11)是哈希字符 2/3-gram + 逻辑回归 SGD——与训练器逐字
同构(特征、更新式、权重帽),离线权重可直接导出同构格式灌入,App 侧零新推理依赖。

## 1. 训练(本地,语料不入库)

- **训练器**:Python 标准库单文件(无 numpy 依赖亦可独立复现核心路径;实际运行环境含
  numpy/sklearn,核心 SGD 为手写标准库实现),特征 parity:
  `body.lowercase()` → 字符 2/3-gram 存在性集合 → `abs(gram.hashCode() % 4096)`
  (Java `String.hashCode` 语义在 Python 侧逐字复刻,含 `Integer.MIN_VALUE` 边界)。
- **语料配比**:80w 按类采样 20 万(8 万垃圾全量 + 12 万正常)+ FBS 全量 14,074 条垃圾
  (14 类并入 spam),共 214,074 条;90/10 洗牌切分,训练 192,666 条 × 8 epochs SGD
  (lr=0.1,与在线 `train` 同参;权重帽 8f)。
- **评测(持有集 21,408 条,@0.9 生产晋升阈值)**:
  acc=0.9690、precision=0.9901、recall=0.9382、FPR=0.0072
  (TP=8737/FP=87/TN=12008/FN=576);@0.5 时 acc=0.9715、prec=0.9699、rec=0.9644、FPR=0.0231。
  选择 @0.9 沿 u11「模型只捕规则漏网的」纪律:误报 87 条为持有集量级,翻案回路持续纠偏。
- **产出**:`pretrained_spam_model.bin`(32,781 bytes;4096 桶全非零、bias=-7.6490、
  trainedCount=192666),v2 同构格式落 `:core:analysis` assets。

## 2. 语料审计(2026-12-15)

- FBS:经 contents API 拉取 14 类文件共 14,077 行(冒号文件名在 Windows 需转义保存;
  本地路径 `D:/tmp/u13-corpus/fbs/`),与论文口径 14K 一致;文本已脱敏。
- 80w.txt:64,501,011 bytes,git blob SHA-1 与上游 `066865c0…` 逐字一致(完整性校验
  通过);800,003 行,label 分布 8 万/72 万。本地路径 `D:/tmp/u13-corpus/rubbish/`,
  **repo 外存放,不提交**。

## 3. 合规与边界

- **语料绝不入库**:训练机本地目录(anywhere outside repo),仓库内只有 32KB 数值权重
  文件——不含可逆的原文语料(哈希桶权重不可还原正文);
- **模型可复现 ≠ 语料可分发**:FBS/80w 均无许可证,本票只用其「训练」不分发语料本身;
  权重文件属衍生数值参数,登记在此供后续审计;
- 训练器脚本不入库(依赖本地语料路径),复现门槛 = 按本票 §1/§2 重拉语料重跑;
- LiteRT/离线多模型对比(sklearn TF-IDF+LinearSVC vs NB,参考项目原路线)**不做**——
  记录为后续可选票,非本票缺口。

## 4. Kotlin 接线

- `AdaptiveSpamModel(store, pretrainedBytes: ByteArray? = null)`:来源优先级 =
  **用户反馈 store > 预训练资产 > 空模型**(反馈永远压过出厂;任一侧坏字节失败安全)。
  序列化 **v2** 与 v1 布局一致仅版本号不同,deserialize 认两版、serialize 恒写 v2。
- **直接启用**:预训练 trainedCount=192666 ≥ 门槛 10 → 冷启动即出分,参与
  `SmsContentAnalyzerImpl` 的 MODEL 晋升(阈值 0.9 不变;码守卫/规则优先顺序不变)。
- `AnalysisModule.adaptiveSpamModel` 以 `@ApplicationContext` 读资产
  `pretrained_spam_model.bin`;读失败 = null(纯反馈路径,启动永不因资产失败)。
- **D1 配套**(`DebugActivity`):分析预览并陈生产模型分(图内单例,与门禁同源),
  新增 `modelStatus()` 快照(trainedCount/bias/nonZeroWeights/fromPretrain)——
  u11 §4 登记的「D1 模型状态卡」后置项就此落地(预期外的同车交付)。

## 5. 测试

- `AdaptiveSpamModelTest` 新增 3 例:预训练资产冷启动直接出分 + 状态标记;
  store 反馈优先于资产;v1 存量字节仍可解码。既有 5 例(冷启动挡板/双向纠偏/
  序列化往返/损坏安全)全绿。
- 门禁:`:core:analysis:test` + `:core:analysis:detekt` + `:app:detekt` +
  `assembleDebug` 全绿;APK 内 `assets/pretrained_spam_model.bin`(32,781 bytes)核实。
- parity 探针(训练器输出 vs Kotlin 特征):`中奖` 首桶等已交叉验证(测试以实现自身
  算桶,避免手抄哈希漂移)。

## 6. 残留/真机

- 真机复测:D1 预览卡 model 行、冷启动首条晋升、误杀翻案回流(在线 SGD 在预训练
  权重上继续学习,lr 与帽值不变);
- 语料时效:FBS(2019 伪基站)/80w 均偏旧,新型话术靠 u11 在线回路 + 规则词表盲扩补;
- T5 异步 tag 腿、u10 负规则仍按原票后置(不在本票)。
