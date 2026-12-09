# 05 — 页面范围与移植深度(烤问)

Type: grilling
Status: resolved
Blocked by: 01, 03

## Question

「conversation 页面除了底栏都抄过来」的边界需要逐项钉死。请对下列每一块给出
**移植 / 保留本仓 / 先跳过**:

1. **移植深度**:整页架构移植(screen+messages+metadata+links+attachment+VM/委托,数据经
   适配器接 `:core:domain`)/ 只搬 UI 组合(状态仍用本仓 359 行 VM)/ 参考式重写。
   推荐:整页架构移植。
2. **媒体选择器**:参照 `mediapicker/`(5,077 行,相机 + 照片 review 全屏浮层)vs 本仓
   `:feature:mediapicker` + `MediaPickerPanelSlot`(AGENTS.md 既有资产)。推荐:保留本仓。
3. **消息详情 / vCard 详情 / 转发 / 加人 / People&Options**:参照是独立 Nav3 目的地;
   本仓有 People&Options、photoviewer、contactpicker。推荐:页面只保留入口回调,
   目的地沿用本仓现有实现,参照侧独立屏不搬。
4. **文本选择/复制宿主**(`ConversationTextSelectionHost`)、**链接确认对话框**、
   **阻塞横幅**、**归档撤销 snackbar**、**SIM 选择器(顶栏)**、**默认短信角色申请**:
   逐项 移植/跳过。推荐:文本选择、链接确认、阻塞横幅、归档撤销移植;SIM 选择器以本仓
   底栏的 SIM 选择为准(顶栏入口跳过);默认短信角色按本仓 SendAllowed 逻辑降级。
5. **附件能力**:图片/视频网格、音频行(播放)、vCard 行、通用文件行、YouTube 预览。
   本仓 `MessageAttachment(uri, contentType)` 是否足以支撑?推荐:图片/通用文件/YouTube
   移植;音频/vCard 依赖 03 票缺口结论。
6. **协议/能力**:参照只有 SMS/MMS;本仓 dev 无 RCS(在另一分支)。RCS 未来接入点是否
   需要在消息模型/状态机上预留?推荐:不预留,后续按 RCS 票单独接。

## Answer

**用户裁定(2026-12-09,原话):「除了底栏,conversation 页全部按他们的设计,包括其中的其他 ui
组件。上游代码能复用的直接复用,避免你重新造轮子与原效果差距过大。」**

逐项落定:

1. **深度** = 整页架构移植 + **直接复用上游代码/组件**(不重画、不换成我们的实现)。
   `screen/`、`messages/`、`metadata/`、`links/`、`attachment/` 及它们用到的
   `ui/common/components` 子集,全部按上游代码搬;能原样用的原样用。
2. **底栏(composer/)= 排除**,且**媒体选择器与相机属于底栏的一部分**(用户 2026-12-09
   补充裁定)→ `composer/`、`audio/`、`mediapicker/` 三者全部排除,沿用本仓
   `ChatComposerBar` + `:feature:mediapicker` slot。
3. **消息详情 / vCard 详情 / 转发 / 加人**:参照是独立目的地,本仓已有对应屏
   (MessageActions 详情、photoviewer、contactpicker);页面只保留入口回调,独立屏沿用本仓。
4. **文本选择/复制宿主、链接确认、阻塞横幅、归档撤销 snackbar、顶栏 SIM 选择、默认短信角色**:
   随页面一起移植(上游组件,不重画);SIM 选择以本仓底栏为准,顶栏入口按上游保留与否
   在实现时按"能复用就复用"处理。
5. **附件能力**:图片/视频网格、音频行、vCard 行、通用文件行、YouTube 预览全部按上游
   移植;本仓 `MessageAttachment` 缺的字段按 13 票扩域补齐。
6. **协议/能力**:RCS 不预留,后续 RCS 票单独接。

关键后果:**ADR-0006(自绘 m3 禁令)对本移植包不适用** → 见 12 票裁定;
令牌值按上游(见 11 票);证书/许可按 04 票(已裁定 AOSP 平台许可)。
