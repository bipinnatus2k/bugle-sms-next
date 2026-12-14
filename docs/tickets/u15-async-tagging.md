# u15 — T5 异步打标腿 + 垃圾箱子分类展示(FBS 14 类原样,兑现 u9 §3.6)

**状态:实现完成(2026-12-15)。** 前置:u9(分析侧表 tags 列预留 + §3.6 设计)、
u14(两域总开关教训:独立协程收集)。用户裁定(2026-12-15):分类学 = **FBS 14 类原样**;
范围 = **含 UI 消费面**(票面 §3.6 原登记「消费面另立票」,本票一并落地)。

## 0. 设计(票面 §3.6 落位)

- **触发点**:`ReceiveSmsUseCase.receive` 通知落定后 `enqueueTagging(messageId, text)`
  ——fire-and-forget(p票面 §3.6「通知落定后」);拦截行同样打标(垃圾箱子分类展示需要)。
- **分类器**:[MessageTagClassifier] 域接口 `:core:domain`,实现 `:core:analysis`
  (词面计分起步:14 类各自词表,命中数降序、并列枚举序;无命中 = null 不写)。
  词表与拦截词表同源语汇、独立维护(分类轴 ≠ 拦截轴);坏/空正文恒 null。
- **写腿**:IO SupervisorJob 作用域内 `AnalysisDao.updateTags(messageId, json)`
  (无分析行 = no-op 更新;`tags` = [MessageTagsJson] 枚举名 JSON 数组,门禁不读)。
  任何异常只落 RingLog `TAG` 行,永不回抛接收链(失败安全 = tags 空)。
- **读面/展示**:`observeSpamRows` 投影 `ma.tags` → `SpamRow.tags` → 域 `SpamMessage.tags`
  (默认空,存量替身零波) → 垃圾箱行主标签徽标(第一标签,双语 14 串资源)。
  无标签行不渲染徽标(存量未打标行天然兼容)。

## 1. 分类学(FBS 14 类原样)

AD_LOAN / AD_NETWORK_SERVICE / AD_OTHER / AD_REAL_ESTATE / AD_RETAIL /
FR_FINANCIAL / FR_OTHER / FR_PHISHING_BANK / FR_PHISHING_OTHER /
IL_ESCORT_SERVICE / IL_FAKE_ID_AND_INVOICE / IL_GAMBLING /
IL_POLITICAL_PROPAGANDA / OTHER(CCS'20 伪基站数据集口径,枚举序即裁决并列序)。

## 2. 改动面

- `core/domain`:MessageTag 枚举 + MessageTagsJson 编解码 + MessageTagClassifier 接口;
  SpamMessage.tags(默认空)。
- `core/analysis`:MessageTagClassifier 实现 + AnalysisModule 绑定。
- `core/data`:AnalysisDao.updateTags + observeSpamRows 加 tags 投影;
  ReceiveSmsUseCase 构造注入 tagClassifier/tagScope + enqueueTagging;
  DataModule receiveSmsUseCase 注入图内分类器单例。
- `feature/spambox`:行徽标 + tagLabelRes 14 映射 + 双语字符串。

## 3. 测试

- 分类器(MessageTagClassifierTest 7 例):贷款/赌博/银行钓鱼/零售样句主类 +
  正常消息/验证码/空白恒 null。
- 接收链(ReceiveSmsUseCaseTest +2):命中正文打标落库(`["AD_LOAN"]`,受控调度器 +
  轮询等 Room 写;Room 写在自身执行器上,测试时钟推不完它)+ 无命中 tags 仍 null。
- 垃圾箱屏(SpamboxScreenTest +1):已打标行渲染主标签徽标(资源断言,不重打文案)。
- 门禁:domain/analysis/data/spambox 测试 + detekt(五模块)+ assembleDebug 全绿。

## 4. 残留

- LiteRT 完整 T6 仍按 u13 登记后置(可选票);词面分类器精度以真机样本回流调优
  (词表增删不动结构,同 SpamRulesEngine 纪律);
- 存量历史消息无 tags(只打新收消息;回填批量打标未做,需要时另票);
- 搜索按标签过滤未做(本票消费面 = 垃圾箱徽标;全量搜索过滤另票)。
