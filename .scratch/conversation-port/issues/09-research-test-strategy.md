# 09 — 测试与验证策略(研究)

Type: research
Status: open
Blocked by: 05

## Question

参照页的测试形态:conversation 子树 251 个测试文件,screen 包 40 files / 6,952 行;
`app/src/sharedTest` 提供 `BaseConversationScreenTest`(AndroidComposeRule v2 + mockk
`ConversationScreenModel`)、`BaseConversationViewModelTest`(mockk 全部委托)、生命周期/
dispatcher 工具;仓储与 use case 全部 mockk,无 fake 仓储模块。

本仓现状:`feature/conversation` 有 10 个 Robolectric/JUnit 测试文件(2,723 行),
手写 `FakeRepos`(实现 3 个仓储接口),无 mockk;截图三轨只覆盖 `:core:chatui` 与
`:feature:conversationlist`,会话屏不在任何轨道。

请产出:

1. 哪些参照测试可**逐字移植**、哪些需按本仓 fake 风格重写、哪些放弃(如依赖参照
   `AppTheme`/mockk 的)。
2. 是否引入 `mockk`(参照有 1.14.13)以及本仓替代方案(手写 fake / interface 默认实现)。
3. 本仓既有 10 个测试的去留:哪些行为契约必须保留(发送门控、选择模式、顶栏动作、
   日期分隔、事务回滚等),哪些随旧屏删除。
4. 验证门禁:每期 `assembleDebug` + 模块测试 + detekt;是否把会话屏纳入截图三轨
   (Roborazzi 交互态 / 官方引擎静态 / Paparazzi),以及金标准图的确定性锁
   (BugleTheme 参数、qualifiers、固定时间戳)。
5. 导航/生命周期测试:`ConversationActivity` 桥 + assisted VM 的测试形态建议。
6. 先例:本仓 `docs/tickets/instrumented-tests.md`(2026-12-04)曾裁定
   「不移植 GrapheneOS 的 48 个 UI androidTest —— 两个项目 UI 设计不同」。
   本次整页移植推翻了「UI 设计不同」的前提,需重新评估该裁定是否需要随之修订。

## Answer

(待研究)
