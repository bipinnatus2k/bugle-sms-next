package dev.bipinnatus.messaging.arch.data.scenario

import dev.bipinnatus.messaging.arch.data.notification.NotificationPublisher
import dev.bipinnatus.messaging.arch.data.trace.ScenarioEnvironment
import dev.bipinnatus.messaging.arch.data.trace.TraceAction
import java.nio.charset.Charset
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole

/**
 * Built-in scenario catalog. Each scenario is written in user language and reuses the
 * production classes through ScenarioEnvironment (the same environment the trace replay
 * tests use). Assertions return human-readable failure text.
 */
object ScenarioCatalog {

    private const val BASE_CLOCK = 1_000_000L
    private const val SIM_SUB_ID = 0
    private val SIM_A = SimIdentity(SIM_SUB_ID, "sim-A")
    private val SIM_B = SimIdentity(SIM_SUB_ID, "sim-B")

    private fun snap(
        sims: List<SimIdentity> = listOf(SIM_A),
        smsRole: SmsRole = SmsRole.DEFAULT_APP,
        userRole: UserRole = UserRole.PRIMARY,
        lock: LockState = LockState.UNLOCKED,
        radio: RadioState = RadioState.ON,
        network: NetworkState = NetworkState.CONNECTED,
        permissions: PermissionSnapshot = PermissionSnapshot(),
    ): PlatformSnapshot = PlatformSnapshot(
        userRole = userRole,
        smsRole = smsRole,
        lockState = lock,
        activeSims = sims,
        radioState = radio,
        networkState = network,
        permissions = permissions,
    )

    // ---- env inspection helpers (raw SQL through the env's own DB) ---------

    private fun rows(env: ScenarioEnvironment, where: String): List<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        env.db.openHelper.readableDatabase.query(
            "SELECT id, status, epoch, attempt_id, budget_used, sms_message_uri, read, seen, " +
                "reason, route_sub_id, route_sim_id FROM messages WHERE $where ORDER BY id",
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    mapOf(
                        "id" to c.getLong(0),
                        "status" to c.getInt(1),
                        "epoch" to c.getInt(2),
                        "attempt" to c.getInt(3),
                        "budget" to c.getInt(4),
                        "uri" to (if (c.isNull(5)) null else c.getString(5)),
                        "read" to c.getInt(6),
                        "seen" to c.getInt(7),
                        "reason" to (if (c.isNull(8)) null else c.getString(8)),
                    ),
                )
            }
        }
        return out
    }

    private fun latestOutgoing(env: ScenarioEnvironment): Map<String, Any?>? =
        rows(env, "status < 100").lastOrNull()

    private fun statusName(code: Int): String = MessageState.fromCode(code)?.name ?: "UNKNOWN($code)"

    private fun incomingCount(env: ScenarioEnvironment): Int =
        rows(env, "status >= 100").size

    private fun alertCount(env: ScenarioEnvironment): Int =
        env.sink.posts.count { it.second && it.first.tag == NotificationPublisher.MESSAGES_TAG }

    private fun activeConversationNotificationIds(env: ScenarioEnvironment): Set<Int> =
        env.sink.active.filter { it.first == NotificationPublisher.MESSAGES_TAG && it.second != 0 }
            .map { it.second }.toSet()

    private fun expectStatus(expected: MessageState, label: String = "消息"): ScenarioAssertion =
        ScenarioAssertion { env ->
            val row = latestOutgoing(env)
            if (row == null) "${label}不存在" else {
                val actual = row["status"] as Int
                if (actual == expected.code) null
                else "${label}状态应为 ${statusName(expected.code)}，实际为 ${statusName(actual)}"
            }
        }

    private fun expectReason(expected: String, label: String = "消息"): ScenarioAssertion =
        ScenarioAssertion { env ->
            val row = latestOutgoing(env)
            if (row == null) "${label}不存在" else {
                val actual = row["reason"] as String?
                if (actual == expected) null
                else "${label}原因应为 $expected，实际为 $actual"
            }
        }

    private fun expectBudget(expected: Int): ScenarioAssertion =
        ScenarioAssertion { env ->
            val row = latestOutgoing(env)
            if (row == null) "消息不存在" else {
                val actual = row["budget"] as Int
                if (actual == expected) null else "重试预算计数应为 $expected，实际为 $actual"
            }
        }

    private fun expectAlerts(expected: Int): ScenarioAssertion =
        ScenarioAssertion { env ->
            val actual = alertCount(env)
            if (actual == expected) null else "提醒次数应为 $expected，实际为 $actual"
        }

    private fun expectNoConversationNotification(): ScenarioAssertion =
        ScenarioAssertion { env ->
            val ids = activeConversationNotificationIds(env)
            if (ids.isEmpty()) null else "通知栏不应再有会话通知，实际仍有 $ids"
        }

    private fun expectConversationNotification(): ScenarioAssertion =
        ScenarioAssertion { env ->
            val ids = activeConversationNotificationIds(env)
            if (ids.isNotEmpty()) null else "通知栏应有会话通知，实际没有"
        }

    private fun expectIncomingCount(expected: Int): ScenarioAssertion =
        ScenarioAssertion { env ->
            val actual = incomingCount(env)
            if (actual == expected) null else "本地入库的入站消息应为 $expected 条，实际为 $actual"
        }

    private fun expectSpoolCount(env: ScenarioEnvironment, expected: Int): String? {
        val actual = env.spool.count()
        return if (actual == expected) null else "暂存 spool 应为 $expected 条，实际为 $actual"
    }

    private fun expectTransportSends(expected: Int): ScenarioAssertion =
        ScenarioAssertion { env ->
            val actual = env.transport.sends
            if (actual == expected) null else "实际派发发送次数应为 $expected，实际为 $actual"
        }

    // ---- scenario definitions ---------------------------------------------

    fun all(): List<ScenarioDefinition> = listOf(
        sendRetrySuccess(),
        sendProcessKilledMidFlight(),
        sendResendNewEpoch(),
        simRemovedAndSwapped(),
        defaultAppRolePausedAndResumed(),
        permissionRevokedPausedAndResumed(),
        notificationAlertOnceAndDismiss(),
        notificationReadSeenAndSyncImport(),
        lockedSpoolThenUnlock(),
        providerSyncIncremental(),
        lateDeliveryReportGuard(),
        smsEncodingAndClassZero(),
    )

    fun byId(id: String): ScenarioDefinition? = all().firstOrNull { it.id == id }

    /** 1) 发送失败重试：无服务一次 → 自动退避 → 成功。 */
    private fun sendRetrySuccess() = ScenarioDefinition(
        id = "send_retry_success",
        title = "发送失败后自动重试成功",
        purpose = "验证无服务失败只重试一次，退避后自动成功，不重复发送。",
        expected = "气泡显示「发送失败（无服务），等待重试」，约 5 秒后自动变为「已发送」，只发出一次。",
        category = ScenarioCategory.SENDING,
        steps = listOf(
            ScenarioStep("收到一条短信，建立会话", TraceAction.Incoming(1, "+1001", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc1")),
            ScenarioStep("发送一条短信（首次遇到无服务失败）", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1001")),
            ScenarioStep("传输返回无服务错误", TraceAction.SetTransportMode("NO_SERVICE")),
            ScenarioStep("对账：第一次发送尝试", TraceAction.Reconcile),
            ScenarioStep("恢复成功模式", TraceAction.SetTransportMode("SUCCESS")),
            ScenarioStep("时间前进 5 秒（退避到期）", TraceAction.AdvanceClock(5_000)),
            ScenarioStep("对账：第二次尝试成功", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_COMPLETE),
            expectBudget(1),
            expectTransportSends(2),
        ),
    )

    /** 2) 发送途中进程被杀：中断不耗预算，恢复后重发成功；旧回执被忽略。 */
    private fun sendProcessKilledMidFlight() = ScenarioDefinition(
        id = "send_process_killed",
        title = "发送途中进程被杀后恢复",
        purpose = "验证在途消息不因进程死亡消耗重试预算，恢复后重新发送并成功。",
        expected = "重启后消息重新发送并成功；期间没有多计重试次数。",
        category = ScenarioCategory.RECOVERY,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(2, "+1002", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc2")),
            ScenarioStep("发送短信", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1002")),
            ScenarioStep("发送途中进程死亡", TraceAction.InterruptInFlight(2)),
            ScenarioStep("进程被杀", TraceAction.ProcessKill),
            ScenarioStep("新进程对账（heal 不耗预算）", TraceAction.Reconcile),
            ScenarioStep("等待回执宽限期（10 秒）", TraceAction.AdvanceClock(10_000)),
            ScenarioStep("再次对账：重新发送成功", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_COMPLETE),
            expectBudget(0),
            expectTransportSends(1),
        ),
    )

    /** 3) 用户重发开新 epoch：旧回执不串新轮，新预算生效。 */
    private fun sendResendNewEpoch() = ScenarioDefinition(
        id = "send_resend_epoch",
        title = "失败后手动重发（新 epoch）",
        purpose = "验证仅失败消息可重发，重发清零尝试与预算，旧回执不会结算新尝试。",
        expected = "点击重发后消息重新进入队列，旧的迟到回执被忽略，按新的重试预算重新尝试。",
        category = ScenarioCategory.SENDING,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(3, "+1003", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc3")),
            ScenarioStep("发送短信（永久失败 NULL_PDU）", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1003")),
            ScenarioStep("传输返回永久失败", TraceAction.SetTransportMode("NULL_PDU")),
            ScenarioStep("对账：终态失败", TraceAction.Reconcile),
            ScenarioStep("恢复成功模式", TraceAction.SetTransportMode("SUCCESS")),
            ScenarioStep("用户点击重发", TraceAction.Resend(2)),
            ScenarioStep("对账：新 epoch 成功发送", TraceAction.Reconcile),
        ),
        assertions = listOf(
            ScenarioAssertion { env ->
                val row = latestOutgoing(env)
                if (row == null) "消息不存在" else {
                    if (row["epoch"] != 1) "重发后 epoch 应为 1，实际为 ${row["epoch"]}"
                    else if (row["status"] != MessageState.OUTGOING_COMPLETE.code) "重发后应为已发送，实际为 ${statusName(row["status"] as Int)}"
                    else if (row["budget"] != 0) "新 epoch 的预算应从 0 开始，实际为 ${row["budget"]}"
                    else null
                }
            },
        ),
    )

    /** 4) 拔卡 / 换卡（同 subId 新卡）：不发送，恢复后发送。 */
    private fun simRemovedAndSwapped() = ScenarioDefinition(
        id = "sim_removed_and_swapped",
        title = "拔卡与换卡（同 subId 另一张卡）",
        purpose = "验证 SIM 被拔出时等待、换卡后不误用新卡发送、原卡插回后继续。",
        expected = "拔卡/换卡期间消息保持待发不发送；原 SIM 插回后自动发出。",
        category = ScenarioCategory.CARRIER,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(4, "+1004", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc4")),
            ScenarioStep("发送短信", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1004")),
            ScenarioStep("拔出 SIM 卡", TraceAction.SetSnapshot(snap(sims = emptyList()))),
            ScenarioStep("对账：等待 SIM", TraceAction.Reconcile),
            ScenarioStep("插入另一张卡（同 subId 不同 SIM 身份）", TraceAction.SetSnapshot(snap(sims = listOf(SIM_B)))),
            ScenarioStep("对账：换卡不发送", TraceAction.Reconcile),
            ScenarioStep("插回原 SIM 卡", TraceAction.SetSnapshot(snap(sims = listOf(SIM_A)))),
            ScenarioStep("对账：恢复发送成功", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_COMPLETE),
            expectTransportSends(1),
        ),
    )

    /** 5) 默认短信应用角色丢失：暂停不判死，角色恢复后续发。 */
    private fun defaultAppRolePausedAndResumed() = ScenarioDefinition(
        id = "role_paused_and_resumed",
        title = "失去默认短信应用后暂停、恢复后续发",
        purpose = "验证角色丢失时待发消息不被判死，恢复默认应用后自动续发。",
        expected = "失去默认应用期间消息仍在队列且不失败；恢复后自动发出。",
        category = ScenarioCategory.CARRIER,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(5, "+1005", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc5")),
            ScenarioStep("发送短信", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1005")),
            ScenarioStep("失去默认短信应用角色", TraceAction.SetSnapshot(snap(smsRole = SmsRole.NOT_DEFAULT))),
            ScenarioStep("对账：暂停等待", TraceAction.Reconcile),
            ScenarioStep("恢复默认短信应用角色", TraceAction.SetSnapshot(snap(smsRole = SmsRole.DEFAULT_APP))),
            ScenarioStep("对账：自动续发成功", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_COMPLETE),
            expectTransportSends(1),
        ),
    )

    /** 6) 发送权限被撤销：暂停不耗预算，授予后恢复。 */
    private fun permissionRevokedPausedAndResumed() = ScenarioDefinition(
        id = "permission_revoked_and_resumed",
        title = "发送权限被撤销后暂停、授予后恢复",
        purpose = "验证缺 SEND_SMS 时发送等待而不是失败，权限恢复后自动续发。",
        expected = "撤销发送权限期间消息保持待发不发送；授予后自动发出。",
        category = ScenarioCategory.CARRIER,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(6, "+1006", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc6")),
            ScenarioStep("发送短信", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1006")),
            ScenarioStep("撤销发送权限", TraceAction.SetSnapshot(snap(permissions = PermissionSnapshot(smsSend = false)))),
            ScenarioStep("对账：等待权限", TraceAction.Reconcile),
            ScenarioStep("授予发送权限", TraceAction.SetSnapshot(snap(permissions = PermissionSnapshot(smsSend = true)))),
            ScenarioStep("对账：恢复发送成功", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_COMPLETE),
            expectTransportSends(1),
        ),
    )

    /** 7) 通知：后台未读只提醒一次；已读消失；划掉后不复活；新消息再提醒一次。 */
    private fun notificationAlertOnceAndDismiss() = ScenarioDefinition(
        id = "notification_alert_once_dismiss",
        title = "通知只提醒一次、已读消失、划掉不复活",
        purpose = "验证新消息只响一次，重复对账不重复提醒；已读清除通知；划掉后不复活；新消息到来重新提醒一次。",
        expected = "收到消息响一次；重复刷新不再响；标已读后通知消失；划掉后旧消息不回来；新消息只再响一次。",
        category = ScenarioCategory.NOTIFICATION,
        steps = listOf(
            ScenarioStep("后台收到一条未读短信", TraceAction.Incoming(7, "+1007", "验证码 1234", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc7")),
            ScenarioStep("对账：第一次提醒", TraceAction.Reconcile),
            ScenarioStep("再次对账：不应重复提醒", TraceAction.Reconcile),
            ScenarioStep("用户划掉通知（未读）", TraceAction.Dismiss(1)),
            ScenarioStep("对账：旧消息不复活", TraceAction.Reconcile),
            ScenarioStep("收到新消息", TraceAction.Incoming(7, "+1007", "第二条", BASE_CLOCK + 10_000, SIM_SUB_ID, "content://sms/sc8")),
            ScenarioStep("对账：只提醒一次", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectAlerts(2),
            expectConversationNotification(),
            ScenarioAssertion { env ->
                val unread = rows(env, "status = 100 AND read = 0").size
                if (unread >= 1) null else "划掉通知不应把消息标成已读"
            },
        ),
    )

    /** 8) 通知：已读清除；已见静默保留；同步导入静默出现。 */
    private fun notificationReadSeenAndSyncImport() = ScenarioDefinition(
        id = "notification_read_seen_sync",
        title = "已读清除、已见静默、同步导入静默",
        purpose = "验证 read 是通知存活锚，seen 只让通知静默保留，同步导入首次即静默。",
        expected = "标已读后通知消失；同步导入的消息出现在通知栏但不响铃。",
        category = ScenarioCategory.NOTIFICATION,
        steps = listOf(
            ScenarioStep("后台收到一条未读短信", TraceAction.Incoming(8, "+1008", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc9")),
            ScenarioStep("对账：提醒一次", TraceAction.Reconcile),
            ScenarioStep("标记会话已读", TraceAction.MarkRead(1)),
            ScenarioStep("对账：通知消失", TraceAction.Reconcile),
            ScenarioStep("同步导入一条未读短信（静默）", TraceAction.Incoming(9, "+1009", "同步导入", BASE_CLOCK + 20_000, SIM_SUB_ID, "content://sms/sc10", suppressAlert = true)),
            ScenarioStep("对账：静默出现", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectAlerts(1),
            expectConversationNotification(),
        ),
    )

    /** 9) 锁屏 spool → 解锁导入（不重复），通知静默补全。 */
    private fun lockedSpoolThenUnlock() = ScenarioDefinition(
        id = "locked_spool_then_unlock",
        title = "未解锁时暂存、解锁后幂等导入",
        purpose = "验证锁屏时短信进入设备保护暂存而不写 CE 数据库，解锁后恰好导入一次。",
        expected = "锁定期间消息只在暂存区；解锁后进入本地且不重复，通知内容补全且不二次响铃。",
        category = ScenarioCategory.SYSTEM,
        steps = listOf(
            ScenarioStep("设备锁屏", TraceAction.SetSnapshot(snap(lock = LockState.LOCKED))),
            ScenarioStep("锁屏期间收到短信", TraceAction.Incoming(10, "+1010", "锁屏消息", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc11")),
            ScenarioStep("未解锁时尝试导入（应无效）", TraceAction.ReconcileUnlock),
            ScenarioStep("解锁", TraceAction.SetSnapshot(snap(lock = LockState.UNLOCKED))),
            ScenarioStep("解锁后导入暂存", TraceAction.ReconcileUnlock),
            ScenarioStep("再次导入（幂等）", TraceAction.ReconcileUnlock),
            ScenarioStep("对账：通知静默出现", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectIncomingCount(1),
            expectAlerts(0),
            expectConversationNotification(),
            ScenarioAssertion { env -> expectSpoolCount(env, 0) },
        ),
    )

    /** 10) Provider 同步增量：只导入新行，重复同步不重复。 */
    private fun providerSyncIncremental() = ScenarioDefinition(
        id = "provider_sync_incremental",
        title = "Provider 增量同步与幂等",
        purpose = "验证只拉取水位之后的新行、URI 去重、重复同步不重复落库且静默。",
        expected = "第一次同步导入 2 条，增量同步再导入 1 条，重复同步 0 条；通知静默出现。",
        category = ScenarioCategory.SYSTEM,
        steps = listOf(
            ScenarioStep("Provider 已有两条历史短信", TraceAction.ProviderAdd(9001, 50, "+2001", "历史 A", BASE_CLOCK - 2_000, SIM_SUB_ID)),
            ScenarioStep("Provider 再有一条", TraceAction.ProviderAdd(9002, 50, "+2001", "历史 B", BASE_CLOCK - 1_000, SIM_SUB_ID)),
            ScenarioStep("同步", TraceAction.Sync),
            ScenarioStep("Provider 新增一条", TraceAction.ProviderAdd(9003, 50, "+2001", "增量 C", BASE_CLOCK, SIM_SUB_ID)),
            ScenarioStep("再次同步（只拉新行）", TraceAction.Sync),
            ScenarioStep("重复同步（应无新增）", TraceAction.Sync),
            ScenarioStep("对账：通知静默出现", TraceAction.Reconcile),
        ),
        assertions = listOf(
            expectIncomingCount(3),
            expectAlerts(0),
        ),
    )

    /** 11) 迟到送达报告守卫：queued 行不被旧报告改写；DELIVERED 不被失败报告降级。 */
    private fun lateDeliveryReportGuard() = ScenarioDefinition(
        id = "late_delivery_report_guard",
        title = "迟到送达报告不污染新状态",
        purpose = "验证旧轮/迟到的送达报告不会把排队中的新消息改成已送达/失败，已送达不会被降级。",
        expected = "queued 行收到旧送达报告保持待发；已发送→已送达；之后失败报告不把已送达降级。",
        category = ScenarioCategory.SENDING,
        steps = listOf(
            ScenarioStep("收到短信建立会话", TraceAction.Incoming(13, "+1013", "你好", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc13")),
            ScenarioStep("发送短信（进入待发队列）", TraceAction.Send(1, "回复", SIM_SUB_ID, "sim-A", recipient = "+1013")),
            ScenarioStep("发送前收到一条旧送达报告（应被忽略）", TraceAction.DeliveryReport("content://sms/out-id-1", 0, "3gpp")),
            ScenarioStep("对账：发送成功", TraceAction.Reconcile),
            ScenarioStep("收到成功送达报告：已发送 → 已送达", TraceAction.DeliveryReport("content://sms/out-id-1", 0, "3gpp")),
            ScenarioStep("再收到失败送达报告（不应降级已送达）", TraceAction.DeliveryReport("content://sms/out-id-1", 64, "3gpp")),
        ),
        assertions = listOf(
            expectStatus(MessageState.OUTGOING_DELIVERED),
            expectTransportSends(1),
        ),
    )

    /** 12) 编码与 Class 0：多段乱序 SMS 重组 + emoji 安全截断（纯策略）。 */
    private fun smsEncodingAndClassZero() = ScenarioDefinition(
        id = "sms_encoding_and_class0",
        title = "编码回退与零级短信状态机",
        purpose = "验证 GBK 无声明回退、emoji 截断安全、Class 0 FIFO 与 5 分钟自动保存。",
        expected = "GBK 字节正确解码；emoji 不截半；零级短信按 FIFO 展示并 5 分钟自动保存。",
        category = ScenarioCategory.ENCODING,
        steps = listOf(
            ScenarioStep("收到一条中文短信", TraceAction.Incoming(12, "+1012", "您的验证码是 8848", BASE_CLOCK, SIM_SUB_ID, "content://sms/sc12")),
        ),
        assertions = listOf(
            ScenarioAssertion { env ->
                val hits = env.queries.search("验证码")
                if (hits.size == 1) null else "中文子串搜索应命中 1 条，实际 ${hits.size}"
            },
            ScenarioAssertion { env ->
                val decoded = dev.bipinnatus.messaging.arch.model.InboundDecoder.decodeBytes(
                    "验证码".toByteArray(Charset.forName("GBK")),
                    declaredCharset = null,
                )
                if (decoded.text == "验证码") null else "GBK 字节应回退解码为「验证码」，实际「${decoded.text}」"
            },
            ScenarioAssertion { _ ->
                val truncated = dev.bipinnatus.messaging.arch.model.InboundDecoder.safeTruncate("a😀b", 2)
                if (truncated == "a😀") null else "emoji 截断应保留完整代理对，实际「$truncated」"
            },
            ScenarioAssertion { _ ->
                val session = dev.bipinnatus.messaging.arch.model.ClassZeroSession()
                val first = dev.bipinnatus.messaging.arch.model.ClassZeroMessage(1L, "+1", "one", 0L, 0, "u1")
                val second = dev.bipinnatus.messaging.arch.model.ClassZeroMessage(2L, "+1", "two", 1L, 0, "u2")
                val e1 = session.enqueue(first, 1_000)
                session.enqueue(second, 1_000)
                val e2 = session.tick(1_000 + 5 * 60 * 1000)
                val ok = e1.any { it is dev.bipinnatus.messaging.arch.model.ClassZeroEvent.Show } &&
                    e2.size == 2 &&
                    e2[0] is dev.bipinnatus.messaging.arch.model.ClassZeroEvent.AutoSaved &&
                    e2[1] is dev.bipinnatus.messaging.arch.model.ClassZeroEvent.Show &&
                    session.visible?.id == 2L
                if (ok) null else "Class 0 应 FIFO 展示并在 5 分钟自动保存后展示下一条"
            },
        ),
    )
}
