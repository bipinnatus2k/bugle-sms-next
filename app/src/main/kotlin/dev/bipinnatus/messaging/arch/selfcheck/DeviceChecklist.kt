package dev.bipinnatus.messaging.arch.selfcheck

import org.json.JSONArray
import org.json.JSONObject

data class DeviceChecklistItem(
    val id: String,
    val title: String,
    val expected: String,
    val steps: List<String>,
)

data class ChecklistEntry(
    /** null = 未记录, true = 通过, false = 失败. */
    val passed: Boolean? = null,
    val note: String = "",
)

/**
 * Human-only checklist: things a machine harness cannot confirm (real OS surfaces,
 * real radio, real lock screen). Each item is phrased as observable behavior with a
 * one-line expectation; results are persisted and exportable as a report.
 */
object DeviceChecklist {
    val items: List<DeviceChecklistItem> = listOf(
        DeviceChecklistItem(
            id = "permission_prompt",
            title = "1. 通知权限与渠道",
            expected = "首次运行时系统弹出通知权限请求；授权后应用通知渠道可用、可收到测试通知。",
            steps = listOf("在设置/高级页确认通知权限状态", "如未授权，点击「授权通知」并观察系统弹窗", "授权后切到后台等待测试通知"),
        ),
        DeviceChecklistItem(
            id = "real_send_receive",
            title = "2. 真实发信与收信",
            expected = "发送短信后气泡先显示「发送中」再显示「已发送/已送达」；收到回复时出现对应会话。",
            steps = listOf("打开一个聊天，向本机另一号码或运营商服务号发送一条短信", "观察发送状态变化", "让对方回复或发短信给自己，确认收件与提醒"),
        ),
        DeviceChecklistItem(
            id = "notif_alert_once",
            title = "3. 后台新消息只响一次",
            expected = "退出应用到后台后收到一条新短信：响铃/横幅只出现一次；重复刷新/进程重启不会重复响。",
            steps = listOf("按 Home 让应用进入后台", "用另一台设备发来一条新短信", "记录响铃次数，等待 10 秒后再次确认没有第二次响铃"),
        ),
        DeviceChecklistItem(
            id = "notif_read_clear",
            title = "4. 已读后通知消失",
            expected = "点开通知进入会话或标记已读后，系统通知栏中该会话通知消失，不残留。",
            steps = listOf("保持有一条未读通知", "点通知进入会话（或点击「标记已读」）", "下拉通知栏确认该通知已消失"),
        ),
        DeviceChecklistItem(
            id = "notif_dismiss_stays",
            title = "5. 划掉未读通知不复活",
            expected = "把未读会话通知划掉后，消息仍保持未读，但通知不会自己重新出现；新消息到来才会再次提醒一次。",
            steps = listOf("下拉通知栏划掉一条未读会话通知", "等待或触发一次刷新，确认该通知不复活", "再收一条新消息，确认只提醒一次"),
        ),
        DeviceChecklistItem(
            id = "lock_redact",
            title = "6. 锁屏脱敏与解锁补全",
            expected = "锁屏时收到短信，通知仅显示「新消息」且不暴露号码/正文；解锁后内容补全且不会二次响铃。",
            steps = listOf("锁屏（灭屏）后用另一设备发来一条短信", "观察锁屏通知是否只显示「新消息」", "解锁并下拉通知栏，确认显示完整内容且没有再次响铃"),
        ),
        DeviceChecklistItem(
            id = "quick_reply",
            title = "7. 通知快捷回复",
            expected = "在通知栏直接回复后，短信发出并出现在对应会话中，不产生重复回复。",
            steps = listOf("收到一条短信通知后展开通知", "使用系统快捷回复输入并发送一句", "打开应用确认会话中出现一条发出的回复"),
        ),
        DeviceChecklistItem(
            id = "process_reboot_recovery",
            title = "8. 杀进程 / 重启恢复",
            expected = "发送中强杀进程或重启设备后，未发出的消息仍在队列并能恢复完成；不重复发送、不丢失败状态。",
            steps = listOf("在弱网或飞行模式下发送一条短信使其进入待发/重试", "从最近任务划掉应用或重启手机", "恢复网络后重新打开应用，确认消息最终发出且只发一条"),
        ),
        DeviceChecklistItem(
            id = "airplane_weak_network",
            title = "9. 飞行模式 / 弱网",
            expected = "无服务/飞行模式下消息显示等待原因（不误判永久失败）；关闭飞行模式后自动续发。",
            steps = listOf("打开飞行模式后发送一条短信", "观察状态显示等待重试/等待网络", "关闭飞行模式，观察自动发出"),
        ),
        DeviceChecklistItem(
            id = "sim_swap",
            title = "10. 拔卡 / 换卡",
            expected = "拔卡期间待发消息不丢失不误发；插入另一张 SIM（同槽位）不会冒用新卡发送；原卡插回后自动续发。",
            steps = listOf("在双卡/单卡设备上拔掉用于发送的 SIM 后发一条短信", "观察消息保持待发", "如可操作：插入另一张 SIM 验证不发送；插回原卡验证自动发出"),
        ),
        DeviceChecklistItem(
            id = "secondary_class0_mms",
            title = "11. 副用户 / Class 0 / 彩信",
            expected = "副用户下仅通知不落库；Class 0 按顺序展示且 5 分钟自动保存；彩信可下载并有进度/失败原因。",
            steps = listOf("如设备支持多用户，切到副用户收短信", "如运营商支持，发送 Class 0 闪信观察展示顺序与保存", "收发一条彩信并观察下载状态"),
        ),
    )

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
            appendLine("${item.title} => $result")
            appendLine("  预期: ${item.expected}")
            if (entry.note.isNotBlank()) appendLine("  备注: ${entry.note}")
        }
        appendLine()
        val recorded = items.count { entries[it.id]?.passed != null }
        val passed = items.count { entries[it.id]?.passed == true }
        appendLine("汇总: 已记录 $recorded/${items.size}，通过 $passed")
    }
}
