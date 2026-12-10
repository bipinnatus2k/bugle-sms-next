# 23 — 移植页测试与截图轨(后续)

Type: task
Status: open
Blocked by: —

## Question

P7 之后仍缺的验证面:

1. **会话屏截图轨**:现有三轨(Roborazzi / 官方 Compose Preview / Paparazzi)只覆盖
   `:core:chatui` 与 `:feature:conversationlist`;移植会话页未入轨。需选定引擎
   (参考 11 票:交互态 Roborazzi-only;官方/Paparazzi 只取首帧)、固定
   `BugleTheme(dynamicColor=false)`/qualifiers/时间戳三把锁。
2. **:app 槽冒烟**:旧 `ConversationMediaPanelTest` 已随旧屏删除;需为
   `PortComposerSlot` + `MediaPickerPanelSlot` 装配补等价冒烟(附件键 → 面板 →
   选择 → composer chip)。
3. **适配器映射测试**:`ConversationsRepositoryAdapter` 的元数据四流组合/窗口→
   `ConversationMessageData`(状态码/part/60s 聚类/动作可见性)目前只经 data 层窗口
   测试间接覆盖;补直测(fake 域仓储)。
4. 真实窗口首载耗时对比(旧 paging vs 新窗口读)的 `ConvEntryPerf` 复测。

## Answer

(待开工)
