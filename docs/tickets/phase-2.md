# Phase 2 票务图 — Room 数据层接管

Spec:ADR-0001(schema 所有权转移:Room 唯一 SQLiteOpenHelper,旧 DatabaseWrapper 桥接句柄,旧 SQL 原样执行;两步走:先映射后重设计)、ADR-0003(双库,自有库真相源)、Phase 1 回写(W2 实体/10 存疑点、37 条特征测试为安全网)。

**本轮 src/ 冻结的豁免范围(票面申报制)**:仅允许 `DatabaseHelper.java` / `DatabaseWrapper.java` 为所有权转移做最小桥接修改;其余 src/** 仍然冻结;豁免修改必须以"37 条特征测试全绿"为验收门。

环境与提交规范同前;Room 2.8.5/KSP 已在 catalog。

## 任务图

```
X1 :core:data + Room 映射 bugle_db + schema 等价测试 ──┬─ X2 所有权转移桥(legacy 桥接,特征全绿)
                                                       └─ X3 Telephony 网关 + DAO + DataStore 管线
                                                              └─ X4 Sync 引擎(语义按 W1d 锁定;不接线,legacy SyncManager 仍在岗)
全部合并 ─→ V 全绿 + 两轴评审 + 修复 + 回写
```

| 票 | 内容 | 验收 |
|---|---|---|
| X1 | `:core:data` Android library(Room + ksp);5 @Entity(列名/类型/NOT NULL/DEFAULT/索引/外键与 DDL 逐项对齐)+ 3 @DatabaseView(视图 SQL 原文)+ 2 触发器/PRAGMA/默认 self 行(RoomDatabase.Callback);RoomEntity↔domain 映射器(仅映射 W2 已裁决的可表达子集,存疑点登记不硬映射);**schema 等价测试**(:app 测试源集,双开库逐项比对 sqlite_master + PRAGMA table_info,忽略列序与 room_master_table) | 等价测试绿;`:core:data:build` 绿 |
| X2 | 所有权转移:Room 成为 bugle_db 唯一 opener;DatabaseHelper/DatabaseWrapper 最小桥接(读旧码找桥点,桥对象由 :core:data 暴露);CharacterizationTestRule 改为先引导 Room;**37 条特征测试全数保持绿**;新栈与旧栈同文件读写互证测试 | 特征 37 绿 + 桥接互证测试绿 |
| X3 | Telephony 网关接口(:core:domain)与实现(:core:data,ContentResolver on sms/mms,PDU 落库暂委托既有 mmslib——X4 只做 SMS 侧);核心 DAO(conversation list Flow / 会话消息 Flow / drafts);DataStore 管线(新键新库;legacy BuglePrefs 迁移按特征票推迟) | DAO Flow 查询测试绿(-room 测试);网关单测绿 |
| X4 | SyncService:实现 W1d 锁定的语义(批次窗口/脏窗口重扫/全量节流/单飞),注入时钟可测;**不接线运行**(绞杀期 legacy SyncManager 在岗),完成即备胎 | Sync 语义测试绿(对照 W1d 报告逐条) |
| V | 全绿 + 两轴评审 + 修复 + 回写 | 全绿 |

## 实施回写(2026-09-30,票实一致化)

四票全部实施并合并;合并分支 `modern/phase-2` 上 assembleDebug + :app:testDebugUnitTest(48)+ :core:data:test(44)+ :core:domain:test(26)全绿。**bugle_db schema 所有权已移交 Room**(37 条特征测试零改断言保持绿为安全网)。

### 行为发现与裁决

1. **legacy 外键从未生效**(X1 实证):`PRAGMA foreign_keys=ON` 位于 onCreate 框架事务内 = no-op,每连接恒 OFF;Room 逐连接 ON = 行为增强,级联删除从此真实生效。附带实证:android-all 34 上 `SQLiteDatabase.insert` 约束违例不抛(AOSP 吞异常返 -1)。
2. **Room 2.8 无法通过 identity 校验打开 legacy 建的库**(D1-D4 结构差异)——接管设计因此定为"Room 建库、legacy 桥接句柄";本产品流程无 legacy 库(新装 + Sync 历史)。
3. **FK 裁决(X2):维持 ON**,37 条全绿证明 legacy 流程不依赖 FK 不强制。
4. androidx.sqlite 2.6.2 起 FrameworkSQLiteDatabase 整类 internal → 桥以运行时反射取 `delegate` 字段(脆弱点,V/Phase 3 已知)。

### 评审处置

- **修复落地**:RoomSyncService 单飞令牌 try/finally 兜底(取消路径曾可永久楔死);ConversationMapper 写映射 `0L` 兜底改 null 拒绝(防更新静默变插入);:app 冗余 testImplementation 移除。
- **登记不动(Phase 3 处理)**:①**接线收尾票阻塞项**——DatabaseHelper 无句柄兜底分支构成潜在双 owner(wrapper 缓存会钉死 legacy 连接),接线时改 awaitHandle 并删分支;BugleApplication bootstrap 竞态窗口同期加确定性屏障;RoomSyncService 新建会话占位行(conversation_id=null)若逃逸会被在岗 legacy Sync 视为本地行——接线必须独占切换;②telephony TYPE/STATUS 常量三处归一(随 Hilt 票);③BugleDatabase.create 死参数(迁移票启用或删);④测试样板三处收敛;⑤真机首装冒烟(本机无虚拟化,移交用户)。
- SchemaParityTest 在 X2 后改写为 Room 单向断言(桥接后无第二方可比,等价证明存 git 历史);sqlite_master 会剥语句终结 `;`(比对时已归一)。
