package com.android.messaging.debug

import dev.bipinnatus.messaging.core.domain.MessageState

/**
 * 调试工具页信息架构(原型定稿):
 * 双选择器 = 分区导航(响应式) + 滚动页签定页,Pager 一次只显示一页。
 * 本文件是纯模型(无 Compose/Android 依赖),UI 层按它渲染,测试按它断言。
 */

/** 分区(响应式导航的三项;竖屏底栏 / 横屏大屏侧栏)。 */
enum class DebugSection(
    val label: String,
) {
    INJECT("注入"),
    INSPECT("检查"),
    LOGS("日志与环境"),
}

/** 页(Pager 面板;每页一个表或一个动作)。[label] = 页签短名,[headerTitle] = 页头长名。 */
enum class DebugPage(
    val label: String,
    val headerTitle: String,
) {
    ANALYZE("分析预览", "文本分析预览"),
    INJECT_SMS("注入短信", "注入接收短信"),
    FORCE_STATUS("强制状态", "强制消息状态"),
    PENDING_QUEUE("在途队列", "引擎在途队列"),
    NOTIFICATIONS("通知面", "通知面"),
    CONVERSATIONS("会话表", "会话表"),
    MESSAGES("消息表", "消息表"),
    PARTICIPANTS("参与者表", "参与者表"),
    RING_LOG("环形日志", "环形日志"),
    ENVIRONMENT("环境", "环境"),
    SYNC_STATUS("同步", "同步状态"),
}

/** 分区导航形态。 */
enum class DebugNavMode {
    /** 窄竖屏:m3 NavigationBar(底部)。 */
    BOTTOM_BAR,

    /** 横屏 / 大屏:m3 NavigationRail(左侧)。 */
    RAIL,
}

/**
 * 导航注册表(单一事实源):分区 → 页列表,区首页 = 第一项。
 * [DebugNavState.goTo] 的落点语义全由这里驱动。
 */
object DebugNav {

    private val registry: Map<DebugSection, List<DebugPage>> = mapOf(
        DebugSection.INJECT to listOf(
            DebugPage.ANALYZE,
            DebugPage.INJECT_SMS,
            DebugPage.FORCE_STATUS,
        ),
        DebugSection.INSPECT to listOf(
            DebugPage.PENDING_QUEUE,
            DebugPage.NOTIFICATIONS,
            DebugPage.CONVERSATIONS,
            DebugPage.MESSAGES,
            DebugPage.PARTICIPANTS,
        ),
        DebugSection.LOGS to listOf(
            DebugPage.RING_LOG,
            DebugPage.ENVIRONMENT,
            DebugPage.SYNC_STATUS,
        ),
    )

    /** 区内页列表(渲染滚动页签)。 */
    fun pagesOf(section: DebugSection): List<DebugPage> = registry.getValue(section)

    /** 区首页(切区落点)。 */
    fun homeOf(section: DebugSection): DebugPage = pagesOf(section).first()

    /** 页所属区(跨区跳转校验)。 */
    fun sectionOf(page: DebugPage): DebugSection = registry.entries.first { page in it.value }.key

    /** 宽度→导航模式断点(m3 adaptive:≥600dp 用 rail)。 */
    fun navModeForWidth(widthDp: Float): DebugNavMode =
        if (widthDp >= RAIL_BREAKPOINT_DP) DebugNavMode.RAIL else DebugNavMode.BOTTOM_BAR

    /** m3 自适应规范:Compact 窗口 < 600dp 用底栏,Medium/Expanded 用侧栏。 */
    const val RAIL_BREAKPOINT_DP = 600f
}

/**
 * 双选择器状态:当前区 + 当前页。goTo 是唯一变更入口,
 * 页与区不匹配时回退区首页(带 ID 跨区跳转的安全语义)。
 */
data class DebugNavState(
    val section: DebugSection,
    val page: DebugPage,
) {
    /**
     * 跳转:[page] 为 null = 落区首页;[page] 不属于 [section] = 同样落区首页
     * (原型中「点在途队列行 → 强制状态页」这类跨区跳转总是成对给定区+页)。
     */
    fun goTo(section: DebugSection, page: DebugPage?): DebugNavState {
        val targetPages = DebugNav.pagesOf(section)
        val targetPage = if (page != null && page in targetPages) page else DebugNav.homeOf(section)
        return copy(section = section, page = targetPage)
    }

    companion object {
        /** 初始态:注入区首页(分析预览)。 */
        fun initial(): DebugNavState = DebugNavState(DebugSection.INJECT, DebugNav.homeOf(DebugSection.INJECT))
    }
}

/**
 * 强制状态可选档(与原型一致:常用 6 档;取值 = [MessageState.legacyValue],
 * 默认档 = OUTGOING_FAILED(8),UI 按注册表顺序渲染完整标签胶囊)。
 */
object DebugForceOptions {

    data class Option(
        val state: MessageState,
        val labelZh: String,
        val effect: String,
    )

    val all: List<Option> = listOf(
        Option(MessageState.OUTGOING_FAILED, "发送失败（终态）", "失败终态,允许用户手动重发;引擎不会自动重试。"),
        Option(MessageState.OUTGOING_AWAITING_RETRY, "等待退避重试", "发送失败、等退避窗口;到点后引擎自动重发。"),
        Option(MessageState.OUTGOING_YET_TO_SEND, "已提交 · 待发", "已排队未发送;引擎在途队列口径即含此态。"),
        Option(MessageState.OUTGOING_SENDING, "发送中", "正在发送;改成此态可观察超时自愈路径。"),
        Option(MessageState.OUTGOING_COMPLETE, "已发出", "已发送未确认送达;脱离在途队列。"),
        Option(MessageState.INCOMING_COMPLETE, "已接收（入向）", "入向完成态;对出向消息改此态易触发归类异常,慎用。"),
    )

    /** 默认档(现状 DebugScreen 的初始值,原型未改)。 */
    val default: Option = all.first()
}

/**
 * ⓘ 说明键:只放「看不懂才需要」的内容(原型定稿 5 处);标题 = 页名 + 说明。
 * 段落进 Tooltip 正文(非模态,点外关闭)。
 */
enum class DebugInfoKey(
    val page: DebugPage,
    val title: String,
    val paragraphs: List<String>,
) {
    ANALYZE(
        DebugPage.ANALYZE,
        "分析预览说明",
        listOf(
            "直调规则引擎看判定与命中词条、验证码文本。",
            "口径：不落库、不发通知，判定结果只在当前页回显；后续若服务端切模型，本页会与生产判定分叉，见 u9 票面提醒。",
        ),
    ),
    FORCE_STATUS(
        DebugPage.FORCE_STATUS,
        "强制状态说明",
        listOf(
            "数字即状态码，对应旧库 message_status 列；标签为 MessageState 枚举名。本页只开放常用 6 档：8 发送失败（终态）、7 等待退避重试、4 待发、5 发送中、1 已发出、100 已接收。",
            "当前档位效果会在「强制写入…」确认弹层里复述，确认才直写库。也可在「检查 → 在途队列」点任意一行把 ID 带进来。",
        ),
    ),
    PENDING_QUEUE(
        DebugPage.PENDING_QUEUE,
        "在途队列说明",
        listOf(
            "只含状态 4 / 5 / 6 / 7：待发、发送中、重发中、等待退避重试。数字是旧状态码，标签是可读名。",
            "点任意一条可把它的 ID 带到「注入 → 强制状态」页。",
        ),
    ),
    PARTICIPANTS(
        DebugPage.PARTICIPANTS,
        "参与者表说明",
        listOf(
            "最近优先（新行在前）：新注入的参与者 ID 最大，排在最前。",
            "若按升序截断，新行会被藏到列表外——真机 ROUND-4 已实测。所以这里故意反着排。",
        ),
    ),
    RING_LOG(
        DebugPage.RING_LOG,
        "环形日志说明",
        listOf(
            "发送状态机 / 回执 / 扳机 / 自愈取证流，两档环形、单档上限 512 KB，进程被杀也不丢已写行。",
            "行格式：MM-dd HH:mm:ss.SSS [TAG] 消息。复制全文后粘回取证单即可。",
        ),
    ),
    ;

    companion object {
        /** 页 → 说明键(页头 ⓘ 的渲染依据;无键 = 无 ⓘ)。 */
        fun forPage(page: DebugPage): DebugInfoKey? = entries.firstOrNull { it.page == page }
    }
}
