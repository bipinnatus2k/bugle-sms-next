# 0007 - 会话页整页移植 GrapheneOS Messaging(底栏保留本仓)

状态: 已接受 (2026-12-10,用户裁定「全部按他们的设计,底栏保留;能复用的直接复用」)

## 背景

本仓会话页(`feature/conversation` 旧 `ConversationScreen.kt` 1,473 行单体)质量不达标;
用户要求把参照项目 **GrapheneOS Messaging**(`D:\Project\kotlin\Messaging`,
commit `f245ba6119cc002458fdcafbf5871eae0193d14c`)的 conversation 页**除底栏外整页抄过来**,
上游代码能复用的直接复用,避免重造轮子造成与原效果差距过大。

排除面(用户逐项裁定):**底栏 composer、媒体选择器、相机、SIM 卡选择器**保留本仓实现
(`:core:chatui ChatComposerBar` + `:feature:mediapicker` + `MediaPickerPanelSlot`)。

## 许可判定

参照仓是 GrapheneOS 的**系统组件**,随系统本身的许可(AOSP 平台许可,Apache-2.0),
不单独发布;AOSP 内 `packages/apps/*` 无 per-repo LICENSE 文件是常态。用户 2026-12-09
裁定:不构成阻断(早前「无 LICENSE = 默认保留所有权利」的判断已收回)。
代码侧证据:AOSP 衍生 Java 多数保留 Apache 头;GrapheneOS 新写的 Kotlin 文件基本无
per-file 头 —— 许可继承依据是系统组件身份,不是文件头。

## 决定

1. **整页复制 + 少量机械适配**:上游 `ui/conversation/{screen,messages,metadata,links,attachment}`
   及它们用到的 `ui/common`/`ui/core` 共享 UI,落在
   `feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/port/`
   (包名 `dev.bipinnatus.messaging.feature.conversation.port.*`,上游 `com.android.messaging.*`
   机械改写;资源键统一 `port_` 前缀并入 feature res,含 zh-rCN)。
2. **legacy 数据面用兼容层替代**:上游新 UI 仍骑在 AOSP `ConversationMessageData`/
   `MessagePartData`(2,520 行 Java,依赖 DatabaseHelper/MmsUtils/MediaScratchFileProvider)
   上;本仓按 UI/mapper 实际读取面重建为同形 DTO,并由 **`:core:domain` 适配器**装配。
3. **豁免与范围**:
   - ADR-0006(chatui 自绘 m3 禁令)**对移植包豁免**(用户裁定:按上游设计);
     `:core:chatui` 既有/新增通用组件仍守自绘。
   - ADR-0005 净室教条**限定为 stream-chat 源**,不适用于 AOSP 平台许可的系统组件。
4. **底栏/媒体面不移植**:`composer/`、`audio/`(录音在 composer 侧)、`mediapicker/`
   保持本仓实现;`ConversationScreen` 的 `Scaffold(bottomBar = …)` 换成 `:app` 注入的
   `PortComposerSlot`(本仓 `ChatComposerBar` + `MediaPickerPanelSlot`)。
5. **数据缝**:上游窗口读(`Newest/Around`,`hasOlder/hasNewer` 多取一行证明)在
   `:core:domain` 新增 `ConversationWindowRepository`,由 `:core:data` 的 Room 双查询实现;
   消息/元数据/选择态三处上游委托经 `ConversationsRepositoryAdapter` 复用。
   VM 为 lean 版(`PortConversationViewModel`:三委托 + 本仓 composer 状态),
   不搬上游 881 行 composer/audio/mediapicker/SIM 委托。
6. **可见性契约**:`:app` 只经 `PortConversationScreenEntry`(String/lambda/public slot)
   与 `initializeConversationPort(context)` 接触移植层;内部模型不跨模块外泄。

## 后果

- 上游代码以 vendored 树形式维护;同步上游 = 对照 commit `f245ba61` 重放 diff。
- 新增依赖:`kotlinx-collections-immutable 0.5.2`、serialization 插件、
  `androidx-compose-ui-tooling-preview`、feature 模块的 `hilt-navigation-compose`;
  `:app` 增 `:core:chatui` 依赖(底栏 slot 实现)。
- 未移植(后续票):链接确认对话框、联系人卡浮层、加人屏、消息详情/转发导航、
  vCard 解析数据面、置顶/未读/self 切换、附件草稿种子(转发附件)。
- 原 `ConversationScreen.kt`/`ConversationViewModel.kt`/旧测试在设备验证通过后删除(P7);
  本 ADR 落地时它们保留为可回退面。
- detekt:移植包按需加 baseline;`port_` 资源与 `port` 包名是 provenance 检索锚。
