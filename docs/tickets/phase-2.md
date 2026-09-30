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
