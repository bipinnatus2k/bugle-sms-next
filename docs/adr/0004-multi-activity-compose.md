# 0004 - UI 导航拓扑:多 Activity(外部拉起)+ Navigation 3(Activity 内浏览流程)混合

状态: 已接受 (2026-09-30,修订:混合实现 + Nav3)

## 背景

短信应用的任务拓扑是功能本身:per-conversation 文档任务(`documentLaunchMode="always"`)、深链 trampoline、分享入口、`singleTask` 对话框等系统级任务语义必须保留;但应用内部的主干浏览流程(会话内子页、设置子页、查看器等)不需要被外部拉起,放导航栈内更自然。二者不冲突,采用混合实现。

## 决定

**边界规则:需要外部拉起或携带任务/文档语义的页面保留为 Activity;其余浏览型页面归入宿主 Activity 的 Navigation 3 返回栈。**

保留为 Activity(继承原 manifest 属性):
- `ConversationListActivity`(LAUNCHER 主入口)
- `LaunchConversationActivity`(`sms:`/`smsto:`/`mms:`/`mmsto:` 深链 trampoline,`noHistory`+`documentLaunchMode="always"`,负责落任务栈后 finish)
- `ConversationActivity`(会话文档任务,每会话一个 Recents 条目)
- `ShareIntentActivity`(SEND/SEND_MULTIPLE,对话框主题、excludeFromRecents)
- `ClassZeroActivity`(`singleTask`、excludeFromRecents 模态)
- `RemoteInputEntrypointActivity`(通知/wear 回复入口)、`WidgetPickConversationActivity`(APPWIDGET_CONFIGURE)、`PermissionCheckActivity`(权限守卫重定向)
- `ApplicationSettingsActivity`(`NOTIFICATION_PREFERENCES` 深链,系统设置入口)

Navigation 3 目的地(宿主 Activity 内):
- 归 `ConversationActivity`:People & Options、附件选择器、名片详情、图片/视频查看器、消息详情
- 归 `ConversationListActivity`:归档列表、屏蔽参与者、设置子页
- 其余新增子流程一律走 Nav3,除非出现外部拉起需求

Navigation 3 选型(2026-09 核实):稳定线 **1.2.x**(类型化 `NavKey` + `NavDisplay` + `rememberNavBackStack`,无 route 字符串耦合;多模块 = 每 feature 模块提供 entryProvider DSL,`:app` 聚合;deep-link 模块 `navigation3.runtime.deeplink` 已具备但本架构中外部拉起走 Activity,深链仅作后备)。不用 1.3.0-alpha。

## 考虑过的替代方案

- 纯单 Activity + Navigation:抹平任务语义,否决(本轮前案)。
- 纯多 Activity、无栈内导航:每页一个 Activity 过重,返回栈/转场/状态保存全靠手搓,否决。
- Navigation Compose 2.x:成熟且有成熟深链,但 Nav3 的状态化 API(SnapshotStateList 返回栈、类型化 Key)更贴合 Compose 与多模块聚合,选 Nav3。

## 后果

- 跨 Activity 不共享导航栈与 ViewModel;状态唯一来源是 domain/data 层数据库流。
- 各 feature 模块对外暴露两类入口:Activity(manifest + Hilt `@AndroidEntryPoint`)与 Nav3 entryProvider(`:app` 聚合),模块接口需同时承载二者。
- 预测性返回、edge-to-edge 按 Activity 与 Nav3 场景两层生效;Phase 0 的 Compose 基线覆盖两者。
