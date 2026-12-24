package dev.bipinnatus.messaging.arch.selfcheck

import org.json.JSONArray
import org.json.JSONObject

enum class ChecklistKind(val label: String) {
    REAL_SYSTEM("真实系统"),
    SIMULATED("模拟触发"),
}

data class DeviceChecklistItem(
    val id: String,
    val title: String,
    val kind: ChecklistKind,
    val expected: String,
    val steps: List<String>,
)

data class ChecklistEntry(
    /** null = 未记录, true = 通过, false = 失败. */
    val passed: Boolean? = null,
    val note: String = "",
)

/**
 * On-device acceptance checklist. Every item has a concrete entry point in the 操作台 tab
 * (or OS notification shade) so it is actually executable: [ChecklistKind.REAL_SYSTEM]
 * exercises real Android surfaces (notifications, permission, RemoteInput reply, swipe
 * delete) with simulated message input; [ChecklistKind.SIMULATED] exercises the deterministic
 * platform snapshot / fake transport / fake provider adapters.
 */
object DeviceChecklist {
    val items: List<DeviceChecklistItem> = listOf(
        DeviceChecklistItem(
            id = "notification_permission",
            title = "1. 通知权限与渠道（真实系统）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "系统弹出 POST_NOTIFICATIONS 请求；授权后渠道「消息提醒（响铃）」「静默更新（仅显示）」可见并可单独设置；禁用后应用不弹通知。",
            steps = listOf(
                "操作台顶部点「授权通知」→ 观察系统权限弹窗并允许",
                "系统设置→应用→通知：确认存在上述两个渠道",
                "点「通知设置」可直达；回到操作台模拟收到短信，通知应出现",
            ),
        ),
        DeviceChecklistItem(
            id = "compose_send_sms",
            title = "2. 新建联系人发送短信 + 失败自动重试（模拟传输）",
            kind = ChecklistKind.SIMULATED,
            expected = "选联系人/输入号码发送：数据页气泡依次显示 待发送→发送中→已发送；传输模式选「无服务失败（持续）」时进入等待重试（5s/10s/20s 退避、不自动重置模式），切回「成功」后再重试可成功，且只发出一次成功。",
            steps = listOf(
                "操作台→新建消息：点联系人「妈妈」或输入任意号码，填内容，选 SIM A，点「发送」",
                "切到「数据」页：自动进入该会话，观察气泡状态",
                "回操作台把短信传输模式切到「无服务失败（持续）」，再发一条：气泡显示「发送失败（无服务），等待第 1 次重试」并保持该模式不自动重置；切回「成功」并等待退避到期（或点「快进 15 秒」）→「已发送」",
            ),
        ),
        DeviceChecklistItem(
            id = "delayed_send",
            title = "3. 延时发送与后台调度（模拟触发）",
            kind = ChecklistKind.SIMULATED,
            expected = "设置延时 15 秒发送后消息先显示「定时发送」；无需手动点对账，到点自动变为「已发送」（可切到桌面观察后台调度）。",
            steps = listOf(
                "操作台新建消息，点延时「15s」（或输入 10），点发送",
                "数据页看到气泡显示「定时发送（约 N 秒后）」",
                "等待约 15 秒（保持进程存活）：自动变为已发送",
            ),
        ),
        DeviceChecklistItem(
            id = "notification_style_group",
            title = "4. 通知样式与只响一次（真实系统）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "每个会话一条独立 MessagingStyle 通知（显示会话/发件人/内容），不创建应用级组摘要；每条新消息只响一次，重复对账不重复响。若系统对 4 条以上同应用通知自动合并，那是系统行为（高级页通知诊断里 group 为空可确认应用未分组）。",
            steps = listOf(
                "通知权限已授予；操作台模拟收到联系人 A 的一条短信 → 观察通知标题/内容/样式",
                "把发件人改成联系人 B 再模拟一条 → 应看到两条独立会话通知（各自可单独划掉）",
                "多次点「对账」或重复模拟：不应重复响铃/震动；高级页「通知诊断」可核对每次 post 的 channel/group(空)/summary(false)/alert",
            ),
        ),
        DeviceChecklistItem(
            id = "read_clear",
            title = "5. 点通知进入会话并清除通知（真实系统）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "点会话通知直接打开对应会话并标记已读，通知消失；通知上的「标记已读」动作也能清除。",
            steps = listOf(
                "模拟收到某联系人未读短信（通知出现）",
                "下拉点通知本体：应跳到「数据」页对应会话，通知消失",
                "再模拟一条未读短信，在通知上点「标记已读」→ 通知消失，会话消息变已读",
            ),
        ),
        DeviceChecklistItem(
            id = "dismiss_stays",
            title = "6. 划掉通知不复活（真实系统）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "同时有多个会话的未读通知时，划掉其中一个只清除该会话通知，其他会话通知保留；被划掉的消息仍未读，但对账/刷新不会让旧消息通知复活；新消息到来才再提醒一次。",
            steps = listOf(
                "用两个不同发件人各模拟一条未读短信，通知栏出现两条独立通知",
                "只划掉其中一个会话的通知：另一会话通知应保留；点「对账」：被划掉的通知不应重新出现，消息仍为未读",
                "再给被划掉的会话发一条新消息：只提醒一次",
            ),
        ),
        DeviceChecklistItem(
            id = "quick_reply",
            title = "7. 通知快捷回复（真实系统 + 模拟发送）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "通知提供「回复」操作，从通知栏直接回复后：通知消失，会话出现一条已发送的回复，不重复发送。",
            steps = listOf(
                "模拟收到联系人短信（通知可见）",
                "展开通知点「回复」，输入文字发送",
                "切到「数据」页确认会话新增一条已发送消息且只有一条；通知栏该通知消失",
            ),
        ),
        DeviceChecklistItem(
            id = "lock_redaction",
            title = "8. 锁屏脱敏 / 首次解锁前限制（模拟 + 真实系统通知）",
            kind = ChecklistKind.REAL_SYSTEM,
            expected = "普通锁屏：通知只显示「新消息/内容已隐藏」，不暴露号码和正文，解锁后恢复完整内容且不二次响铃。Direct Boot（首次解锁前，「用户锁定」）：收到短信进 spool；新建消息/快捷回复被拒绝或等待，绝不会发送成功；点「已解锁」后导入一次并恢复发送。",
            steps = listOf(
                "普通锁屏：操作台直接模拟收到一条短信，按电源键熄屏后在真机锁屏界面查看 → 应只显示「新消息/内容已隐藏」（publicVersion）；解锁后内容完整且不再响铃",
                "Direct Boot：操作台点「用户锁定（首次解锁前/Direct Boot）」→ 模拟收到短信 → 提示已暂存 spool、数据页不出现",
                "保持用户锁定，在操作台新建消息发送 → 应显示「已拒绝发送：设备未解锁（首次解锁前）」，不产生已发送消息；通知快捷回复也应被拒绝",
                "点「已解锁（首次解锁后）」→ spool 消息恰好导入一次，通知静默出现，发送恢复可用",
            ),
        ),
        DeviceChecklistItem(
            id = "failure_resend",
            title = "9. 发送失败通知与手动重发（模拟传输）",
            kind = ChecklistKind.SIMULATED,
            expected = "永久失败（NULL_PDU）消息显示「发送失败（短信格式无效）」，通知栏出现「Messages not sent」错误通知且只响一次；失败行点「重发」开新 epoch 发送成功，错误通知消失。",
            steps = listOf(
                "操作台短信传输模式切「永久失败（NULL_PDU）」→ 新建消息发送",
                "数据页气泡显示发送失败；通知栏出现错误通知（高级→通知诊断可见 error tag）",
                "切回「成功」；数据页点「重发」→ 消息变为已发送，错误通知消失",
            ),
        ),
        DeviceChecklistItem(
            id = "sim_network_role",
            title = "10. SIM / 网络 / 角色 / 权限等待与恢复（模拟）",
            kind = ChecklistKind.SIMULATED,
            expected = "拔卡/换卡/飞行模式/断网（彩信）/失去默认应用/副用户/撤销发送权限时，待发消息保持待发送/等待且不耗重试预算；恢复对应条件后自动续发成功。传输模式为持久失败时模式保持选中、不自动重置。",
            steps = listOf(
                "操作台点「无 SIM」后新建消息发送 → 气泡显示「待发送（等待：没有可用 SIM 卡）」、不会发送",
                "点「SIM A」→ 自动发出；再试「换卡 SIM B」（同 subId 新卡）→ 不发送，切回 SIM A 后发出",
                "点「飞行模式（radio 关）」后发送 → 气泡显示「待发送（等待：飞行模式（radio 关））」且重复对账也不发送；切回「radio 开（正常信号）」后自动发出",
                "分别试「撤销发送权限」「非默认应用」「副用户」等：发送被拒绝或等待，恢复后可用（彩信用「网络断开」）",
            ),
        ),
        DeviceChecklistItem(
            id = "kill_reboot_spool",
            title = "11. 杀进程/重启恢复与首次解锁前暂存（模拟）",
            kind = ChecklistKind.SIMULATED,
            expected = "待发/等待重试消息在「模拟进程被杀」「模拟重启」后仍在队列，恢复后不重复发送、不重复计重试；首次解锁前收到短信进入 spool，解锁后恰好导入一次且通知静默。",
            steps = listOf(
                "操作台设「无服务失败（持续）」发送一条 → 进入等待重试后点「模拟进程被杀」→ 模式切回「成功」并等待/点对账：最终成功，重试计数不增加",
                "点「用户锁定（首次解锁前/Direct Boot）」→ 模拟收到短信 → 提示已暂存 spool（数据页不出现）",
                "点「已解锁（首次解锁后）」→ 消息进入会话一次，通知静默出现不响铃",
            ),
        ),
        DeviceChecklistItem(
            id = "mms",
            title = "12. 彩信接收与下载状态（模拟）",
            kind = ChecklistKind.SIMULATED,
            expected = "下载成功占位自动变「已接收」；手动下载显示「彩信待手动下载」并在会话提供「下载彩信」；永久失败/过期显示「彩信下载失败」「彩信已过期或不可用」；临时失败按退避自动重试。",
            steps = listOf(
                "操作台彩信模式「成功」→ 点「收到彩信（自动下载）」→ 数据页应显示已接收",
                "操作台新建消息选「彩信 MMS」发送 → 数据页气泡显示已发送（模拟传输）",
                "模式「成功」→ 点「收到彩信（手动下载）」→ 数据页显示待手动下载，点会话内「下载彩信」→ 已接收",
                "模式「下载失败（106）」→ 点「收到彩信（自动下载）」→ 显示下载失败；模式「永久失败（107 不可用）」→ 显示已过期或不可用；点「收到过期彩信」→ 显示已过期或不可用",
                "模式「一次临时失败（自动重试）」→ 收到彩信（自动下载）→ 约 5 秒后自动成功",
                "收件延时：把「收件延时（秒）」设为 5，再点任一彩信/短信/Class 0 按钮 → 约 5 秒后才收到，不会立即出现",
            ),
        ),
        DeviceChecklistItem(
            id = "class0",
            title = "13. Class 0 零级短信展示与 FIFO（模拟）",
            kind = ChecklistKind.SIMULATED,
            expected = "收到多条 Class 0 闪信时全屏弹层按 FIFO 展示：保存/丢弃后显示下一条；不操作 5 分钟后自动保存到会话；队列计数正确。",
            steps = listOf(
                "操作台点「收到 Class 0 闪信」两次（可改内容）",
                "弹层显示第一条与队列剩余数量；点「保存」→ 弹层显示第二条，数据页出现第一条",
                "再收一条 Class 0 并点「快进 5 分钟」→ 当前闪信自动保存进会话",
            ),
        ),
    )

    /** Capabilities intentionally NOT wired to real Android telephony in this validation app. */
    const val NOT_WIRED_NOTE: String =
        "说明：以下是快照模拟，不是真机真实链路——真实 SmsManager 发送/Telephony Provider/SubscriptionManager SIM 状态/" +
            "RoleManager/Keyguard/UserManager/真实网络回调/真实彩信 APN 下载/Class 0 系统广播。" +
            "这些需在生产 app debug 构建接入真实适配器后用同一套检查项验收。"

    fun initialEntries(): Map<String, ChecklistEntry> =
        items.associate { it.id to ChecklistEntry() }

    fun toJson(entries: Map<String, ChecklistEntry>): String {
        val root = JSONArray()
        for (item in items) {
            val entry = entries[item.id] ?: ChecklistEntry()
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("passed", if (entry.passed == null) JSONObject.NULL else entry.passed)
            obj.put("note", entry.note)
            root.put(obj)
        }
        return root.toString()
    }

    fun fromJson(text: String): Map<String, ChecklistEntry> {
        val out = initialEntries().toMutableMap()
        runCatching {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id")
                if (id !in out) continue
                val passed = if (obj.isNull("passed")) null else obj.optBoolean("passed")
                out[id] = ChecklistEntry(passed = passed, note = obj.optString("note"))
            }
        }
        return out
    }

    fun report(
        entries: Map<String, ChecklistEntry>,
        snapshotText: String,
        exportedAt: Long,
    ): String = buildString {
        appendLine("ArchValidation 真机验收报告")
        appendLine("导出时间(epoch ms): $exportedAt")
        appendLine("平台快照: $snapshotText")
        appendLine()
        for (item in items) {
            val entry = entries[item.id] ?: ChecklistEntry()
            val result = when (entry.passed) {
                true -> "PASS"
                false -> "FAIL"
                null -> "未记录"
            }
            appendLine("[${item.kind.label}] ${item.title} => $result")
            appendLine("  预期: ${item.expected}")
            if (entry.note.isNotBlank()) appendLine("  备注: ${entry.note}")
        }
        appendLine()
        val recorded = items.count { entries[it.id]?.passed != null }
        val passed = items.count { entries[it.id]?.passed == true }
        appendLine("汇总: 已记录 $recorded/${items.size}，通过 $passed")
        appendLine()
        appendLine(NOT_WIRED_NOTE)
    }
}
