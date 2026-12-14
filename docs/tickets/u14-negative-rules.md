# u14 — 负规则/豁免词:强豁免一票否决(兑现 u10 §4 后置)

**状态:实现完成(2026-12-15)。** 前置:u10(自定义规则三表 + 缓存 + 拦截规则屏)、
u11/u13(模型晋升缝)。用户裁定(2026-12-15):豁免语义 = **强豁免一票否决**;
本轮范围只做负规则(T5 异步打标、LiteRT 不在本票)。

## 0. 语义(裁定落地)

命中任一豁免词 → verdict 恒 **CLEAN**、intercepted=0,压过:
- 规则计分 SPAM(内置 + 自定义合并判);
- 模型晋升 MODEL(u11/u13)。

仅次于**验证码守卫**:有码恒 CLEAN 且验证码保留(豁免只压判定,不吞码、不改
source——命中豁免且规则有分时 source 仍 RULES,分数保留观测)。

与发件人白名单分工:白名单管「这个发件人永不拦」(门禁层,`senderVerdict==ALLOW`
恒不拦);豁免词管「含此词的正文永不拦」(分析层)。两层顺序:分析器豁免先行
(verdict 面),门禁白黑后行——黑名单仍可拦豁免命中消息(用户对该发件人的显式
拉黑压过正文豁免,票面 §1.4 既定序不变)。

豁免词形态与垃圾规则同形:关键词(contains)/正则,`isRegex` 分形态;无强弱档
(命中即豁免,不计分)。坏正则按无效跳过(与计分同纪律)。

## 1. 数据面(DB v7→v8)

```
intercept_exempt_rules (_id PK, pattern TEXT, is_regex INTEGER)
```

- `MIGRATION_7_8` 纯 CREATE TABLE,无回填;`BugleDatabase.version = 8` +
  schema `8.json` 已生成;`DataModule` 迁移链补 7→8。
- 域:`CustomExemptRule(id, pattern, isRegex)`;`InterceptRulesSource.exemptRules()`
  + `InterceptRuleRepository.observeExemptRules/addExemptRule/removeExemptRule`
  (均带默认实现——存量替身零波及,真实实现全量覆盖)。

## 2. 引擎与组合面(:core:analysis)

- `SpamRulesEngine(+customExemptRules)`:新增 `exemptHits(body)` 独立谓词
  (不进 points/hits;坏正则跳过)。
- `SmsContentAnalyzerImpl(+exempt: (String) -> Boolean)`:verdict 序 =
  码守卫 CLEAN > **豁免 CLEAN** > 规则 SPAM > 模型晋升 SPAM > CLEAN;
  豁免同时挡模型晋升。默认 `{ false }` 兼容既有构造调用。
- `AnalysisModule` 装配:exempt 谓词与 evaluateSpam 同源(独立无状态引擎共用
  `rulesSource::exemptRules` 快照读;空表 = 无豁免,现行为逐字节不变)。

## 3. 缓存/仓库/规则屏(:core:data / :feature:settings)

- `InterceptRulesCache`:快照第四面 `exemptRules` + 独立协程第四流收集
  (顺序 combine 会饿死后续流,单列一协程同 spam 流隔离纪律);`publish` 局部
  更新四面互不重置(synchronized RMW 沿用)。
- `InterceptRuleRepositoryImpl`:observe/add/remove 直达 DAO。
- 「拦截规则」屏第四 section「豁免词(永不拦截)」:添加卡(关键词/正则切换,
  无强弱档)+ 删除;`InterceptRulesViewModel` 加 `exemptRules` 流与转发
  (双语字符串已补 EN/ZH)。

## 4. 测试

- 分析器(SmsContentAnalyzerImplTest +4):豁免压规则 SPAM / 豁免挡模型晋升 /
  码守卫与豁免共存保码 / 豁免未命中照常 SPAM。
- 引擎(SpamRulesEngineTest +3):关键词命中与未命中 / 正则命中 + 坏正则跳过 /
  空表恒假。
- 数据(InterceptRulesCacheTest +1、InterceptRuleRepositoryImplTest +1):
  第四流进快照且名单流不饿死 / 增删直达替身 DAO。
- 门禁:`:core:analysis:test`、`:core:data:test`(Intercept 两类)、
  `:feature:settings:test`、detekt(analysis/data/settings/app)、
  `assembleDebug` 全绿(见提交记录)。

## 5. 残留

- T5 异步打标腿、LiteRT 完整 T6 仍按原票后置(不在本票);
- 豁免词由用户自维护:配宽会漏拦(强豁免的固有代价,票面裁定接受);
  规则屏不做「一键从垃圾箱样本生成豁免词」(样本回流属 u11 面,未登记为本票)。
