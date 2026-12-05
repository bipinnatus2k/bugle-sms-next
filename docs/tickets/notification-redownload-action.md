# 通知「下载」按钮回归（101 待手动下载彩信）

- 状态：**待实现（TODO）** — 2026-12-06
- 来源：原始 UX 追踪（旧 `BugleNotifications.addDownloadMmsAction`）+ 历史复核
- 范围：现代通知器为 **101** 最新行补回「下载」动作；不涉及 106 汇总通知、wearable、会话 UI

---

## 1. 原始用户预期（证据）

旧 `BugleNotifications.kt`（`407df280^`）的 `addDownloadMmsAction`：

- 仅 `MultiMessageNotificationState`，且 `convInfo.getDoesLatestMessageNeedDownload()`
  为真（= `mIsManualDownloadNeeded`，状态 **101**）时挂动作；
- 动作 label = `notification_download_mms`（"Download"，`res/values/strings.xml:235`），
  icon = `ic_file_download_light`；
- Intent 契约：`NotificationReceiver` + `ACTION_MANUAL_REDOWNLOAD_MMS` +
  data `bugle-message://<messageId>`（跨消息唯一性）+ extra `EXTRA_REDOWNLOAD_MESSAGE_ID`；
  `PendingIntent.getBroadcast(..., requestCode = 0, FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE)`；
- 同一 action 也挂到 wearable（现代通知器无 WearableExtender，非目标）。

点击后的业务链（旧 `RedownloadMmsAction`）：`canRedownloadMessage` 只放行
**101/106 且非次用户** → 状态回 102 + `retry_start=now` → 按消息 self 的订阅排水
（这是"返回 subId"的意义）→ `BugleNotifications.update` 立即刷新，撤掉 heads-up。

会话内文案（`res/values/strings.xml:119-134`）：101 显示
"New MMS message to download" / "Tap to download"。

**106 的失败汇总通知在旧实现里没有下载动作**（动作只挂在正常会话通知；106 的入口在
会话内），因此本票不扩展到 106 汇总通知。

## 2. 现状缺口

`MessagingNotifierImpl.postConversationNotification` 目前只加「快捷回复」与「复制验证码」
两个 action；101 的通知正文会显示 "Tap to download"，但**没有任何可点的下载动作**。
消费端已就绪：`NotificationReceiver` 的 `ACTION_MANUAL_REDOWNLOAD_MMS` 分支存在，
`MessageRepository.redownloadMms` 成功后无条件刷新通知（撤 heads-up）。

## 3. 需求（TODO 清单）

- [ ] 在 `postConversationNotification` 的 action 区：当 `latest.isManualDownloadNeeded`
  为真时追加 Download 动作
- [ ] 动作 Intent 严格照旧契约：`NotificationReceiver` + `ACTION_MANUAL_REDOWNLOAD_MMS`
  + `data = bugle-message://<messageId>` + `EXTRA_REDOWNLOAD_MESSAGE_ID`；
  `PendingIntent.getBroadcast(requestCode = 0, FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE)`
- [ ] label `R.string.notification_download_mms`，icon `R.drawable.ic_file_download_light`
- [ ] **不** gate 次用户（与旧实现一致；仓储层会拒绝）；不改 receiver / 仓储语义
- [ ] 单测（`MessagingNotifierImplTest`）：
  - 101 最新行 → 通知 actions 含 title "Download"；其 PendingIntent 的 saved intent
    action / data / extra 正确
  - 100（普通未读）→ 不含该动作
  - 既有 copy-code / reply 动作断言零回归
- [ ] 绿门：`:app:testDebugUnitTest --tests "*MessagingNotifierImplTest"`、
  `:app:detekt`、全量 `testDebugUnitTest jacocoUnitTestVerification -PciSkipScreenshotTracks=true`
- [ ] 提交 dev（`git -c commit.gpgsign=false commit`），提交信息按仓库风格

## 4. 关键文件 / 锚点

- `app/src/main/kotlin/com/android/messaging/datamodel/MessagingNotifierImpl.kt:304`
  （`postConversationNotification`；reply 动作区 `:377`，copy-code `:404`）
- `app/src/main/kotlin/com/android/messaging/receiver/NotificationReceiver.kt:51-56`（消费端）
- `core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/dao/NotificationDao.kt:30-45`
  （`isManualDownloadNeeded = status 101`；未读行集 100/101）
- `core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/sync/SyncConversationOrchestrator.kt:973-986`
  （`redownloadMms` 状态门/次用户门/返回 subId）
- `app/src/test/kotlin/com/android/messaging/datamodel/MessagingNotifierImplTest.kt`
  （`seedCodeConversation` 种子形态、`manager.activeNotifications`、`posted.actions` 断言）
- 资源：`res/values/strings.xml:235`（`notification_download_mms`）、
  `res/drawable/ic_file_download_light.xml`

## 5. 验收

- 101 通知出现「Download」动作，点击会发出 `ACTION_MANUAL_REDOWNLOAD_MMS` broadcast；
  100 通知没有该动作。
- 点按后由既有 receiver → repository 链路把状态推回 102（仓储面已有测试，不重复）。
- 全量门禁绿，dev 分支新增一个提交；推送由用户执行。

## 6. 非目标

- 106 下载失败**汇总通知**的动作（旧实现无；如需要另票）
- wearable 动作（现代通知器未使用 WearableExtender）
- 会话内下载入口（`Message.showDownload` + `ConversationScreen` 已在岗，并有
  `MessageActionsVisibilityTest`）

## 7. 已知风险

- Robolectric 检查动作的 PendingIntent 需用
  `Shadows.shadowOf(action.actionIntent).savedIntent`（API 形态若不适合，则至少断言
  action title 与数量，并在测试注释登记这一限制）。
- `ic_file_download_light` 为 legacy 资源，已确认在仓库内
  （`res/drawable/ic_file_download_light.xml`）。
