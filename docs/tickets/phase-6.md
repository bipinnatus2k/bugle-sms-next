# Phase 6 票务与收敛记录(2026-10-01)

## 已完成
- **失败通知链**(核心项):引擎终态失败(SMS FAILED/紧急号 + MMS 106/107)→ `SendFailureNotifier` 委托缝 → :app `LegacySendFailureNotifier` → `BugleNotifications.update(UPDATE_ERRORS)`(legacy 锚点 ProcessSentMessageAction.java:319)。引擎默认 no-op 保既有 237 测试零改;生产图经 Hilt 注入真实适配器。
- **接收/已读/草稿/归档/删除** 全链路已在 U1/U2 经委托缝落地(Phase 5)。
- **MMS 传输模式**:自动降级已活(Z1 Selector);手动开关 UI 待新设置页(见下)。

## 保留 legacy(真机测试不受影响;后续票)
- 接收通知形态本体(BugleNotifications 的消息聚合通知)——接收链委托它,功能完整;纯 Kotlin 重写属可选打磨。
- 桌面小部件(RemoteViews + MessagingContentProvider 直查)——功能完整;Glance 重写挂起。
- 设置页(legacy SettingsActivity)——TransportModeStore.setMode 的手动开关入口挂起,当前默认 AUTO(平台优先+失败自动降级 HTTP)已可覆盖日常。
- 选人 chips / 分享 / Class 0 / RemoteInput / WidgetPick 的 Compose 翻转——legacy 分支在翻转后的 Activity 里功能完整。
