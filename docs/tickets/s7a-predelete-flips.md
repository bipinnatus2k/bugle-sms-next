# S7a 票面:删除前置翻转 + 偏好迁移(2026-10-03)

目标:清空 S7b 删除清单上的全部"还在岗的 legacy 面"。前置依赖:无硬依赖,与 S6/U4 并行;
**是 S7b 的前置**。

## 任务分解

**P1 PermissionCheck Compose 化**:守卫重定向逻辑(OsUtil 权限检查 → 需授权页 → 回跳)
保留,面 Compose 化;唯一由 `UiUtils.redirectToPermissionCheckIfNeeded` 调用,接缝同既有
`*Access` 模式。

**P2 归档列表去 Activity 化**:入口从 `UIIntentsImpl.launchArchivedConversationsActivity`
改为 **Nav3 入栈**(补上 `ArchivedConversationListKey` 缺失的调用点——审计确认已注册
无入栈);删 manifest 条目与 legacy Activity(归档无 intent-filter,无外部拉起需求)。

**P3 BlockedParticipants Compose 化**:拉黑列表 + 解拉黑;数据走既有仓库面,操作经
`UpdateDestinationBlocked` 委托缝(转正后随 S7b 删 Action)。

**P4 PeopleAndOptions 整屏翻转**:通知开关/置顶/拉黑/归档/每卡选项 + **加参与者流**
(ContactPickerFragment 的 PICK_MORE/MAX 模式,s2-contactpicker.md:28 挂账补齐,
复用 `:feature:contactpicker` 自写 chips)。

**P5 License 屏**:纯文本,最简 Compose 化(内容清单保留)。

**P6 BuglePrefs 三件套 → DataStore 全量迁移**
`BugleApplicationPrefs`/`BugleSubscriptionPrefs`/`BugleWidgetPrefs` → `MessagingDataStore`:
键位对照表 + **首启一次性迁移**(legacy xml 值搬入,版本号标记防重跑)+ 每卡实例;
`bugle_widgets` 一并迁入,S5 的 `GlanceConversationWidget` 读点同步切换(进程内可读);
`LegacySettingsRepository` 退役,`SettingsRepository` 直连 DataStore。
**通知铃声维持渠道制不回退**(既定刻意差异,迁移时确认不恢复 per-pref 细粒度)。

## 验收
零漂移往返测试(既有模式)+ P6 迁移测试(预置旧 xml 值 → DataStore 读取一致,重复
启动不重迁);全仓绿。
**真机清单**:五屏全操作;通知/每卡设置改动生效;旧安装覆盖升级后偏好无丢失
(重点:SIM 偏好、送达报告开关、widget 绑定不丢);归档入口进出;加参与者全流程。
