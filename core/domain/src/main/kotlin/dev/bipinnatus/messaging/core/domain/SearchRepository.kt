package dev.bipinnatus.messaging.core.domain

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 短信/彩信的**复合搜索**仓库(U7 + 方向 B 重设计票:六维过滤)。
 *
 * 读路径:应用自有库(Room,ADR-0003 的真相源;telephony 是互操作镜像,不参与搜索)。
 * 检索语料 = 消息的**文本部件**(text/plain、text/html、application/vnd.wap.xhtml+xml,
 * 与会话页消息流的文本判定同口径)+ 彩信 **mms_subject**;纯附件消息(无文本部件且无
 * 主题)不在语料内,永不命中。
 *
 * 语义登记(实现的 SQL 侧逐条落位,见 :core:data SearchDao):
 *  - **子串匹配**(contains),整串按字面处理——不拆词、不改写;查询串里的
 *    `%`/`_`/`\` 一律转义为字面量,不做 SQLite 通配。
 *  - **大小写**:SQLite LIKE 的原生规则 = ASCII 不区分大小写;非 ASCII(含中文,
 *    中文无大小写)按字面比较。拉丁全角扩展(如德文 ä/Ä)不折叠。
 *  - **草稿剔除**(`message_status = 3`,与会话页消息流同谓词);归档会话、拉黑参与者的
 *    消息**不剔除**(归档/拉黑只是列表呈现位,消息内容仍属检索范围)。
 *  - **复合 = 各维 AND**:[MessageSearchQuery] 的六维同时给足才命中的是交集;单给
 *    一个 = 只按该维筛;每维空缺(空串/空集/ALL)即该维不过滤。
 *  - **排序**:[MessageSearchQuery.sort] 决定方向(默认新→旧),键一为消息本机时刻
 *    接收/创建时间、键二为行 id(固定全序,[PagingData] 的 LIMIT/OFFSET 窗口依赖
 *    全序防跨页重排);升序时两键同翻向。
 *  - 无任一维 = 无可检维:发**空流**(UI 显示历史/设置入口面,不展示消息浏览面)。
 */
interface SearchRepository {

    /**
     * 按复合条件检索消息,分页流([PagingData] 承载长结果集;领域面只持有不可变的
     * 懒流描述,页大小/占位符策略是实现细节)。数据变化由 Room 失效驱动自动重放
     * (收发/同步落库无需手动刷新)。
     */
    fun searchMessagesPaged(query: MessageSearchQuery): Flow<PagingData<MessageSearchResult>>
}

/**
 * 消息方向维(收件 = 入向状态码 ≥100,发件 = 出向;判定与 [MessageState.isIncoming]/
 * [MessageState.isOutgoing] 同源:入向 = ≥100,其余即出向——含草稿 3 与未知码
 * (数据层搜索 SQL 已剔除草稿,此兜底只对齐真值表,不额外猜测方向))。
 */
enum class MessageSearchDirection {
    ALL,
    INCOMING,
    OUTGOING,
    ;

    companion object {
        /** 由旧库 `message_status` 数值派生方向(null 按出向兜底,同 [MessageState.isOutgoing] 的「非入向即出向」)。 */
        fun fromStatusLegacyValue(legacyValue: Int?): MessageSearchDirection =
            if (legacyValue != null && legacyValue >= MessageState.INCOMING_COMPLETE.legacyValue) {
                INCOMING
            } else {
                OUTGOING
            }
    }
}

/** 内容类型维(文本 = 仅文本部件;含附件 = 另有非文本部件)。多选,空集 = 全部。 */
enum class MessageContentKind {
    TEXT,
    HAS_ATTACHMENT,
}

/** 已读状态维(`messages.read` 列)。多选,空集 = 全部。 */
enum class MessageReadState {
    UNREAD,
    READ,
}

/**
 * 发送方来源维(联系人 = 对方已在通讯录中有名;服务号 = 无联系人名条目的号码型发送方)。
 * 多选,空集 = 全部。数据层按参与者 `full_name` 有无投影到 [MessageSearchResult.senderKind]。
 */
enum class MessageSenderKind {
    CONTACT,
    SERVICE,
}

/** 时间排序方向(键系见 [SearchRepository] 契约)。 */
enum class MessageSearchSort {
    NEWEST_FIRST,
    OLDEST_FIRST,
}

/**
 * 时间范围维。
 *
 * 预置档([Last7Days]/[Last30Days])按调用方传入的 now 解析为 `[now - N 天, +∞)`;
 * 自定义档按**本地时区**的起止日期(含端点)折算为半开区间
 * `[start 00:00, (end + 1 天) 00:00)`——与 UI 日期选择器的「那一天」语义一致。
 * 起 > 止(含退化为空集的越界)恒为空区间,由 [fromInclusiveMillis]/[untilExclusiveMillis]
 * 返回交叉哨兵(Long.MAX_VALUE/Long.MIN_VALUE),数据层据此命中零行(不抛不猜)。
 */
sealed interface MessageSearchTimeRange {

    /** 全部时间(不过滤)。 */
    data object AllTime : MessageSearchTimeRange

    /** 近 7 天(now 起算,整窗为 now - 7×24h)。 */
    data object Last7Days : MessageSearchTimeRange

    /** 近 30 天(now 起算)。 */
    data object Last30Days : MessageSearchTimeRange

    /**
     * 自定义日期区间(本地日期,含端点;[startDateEpochDay] ≥ [endDateEpochDay]
     * 时为有效窗,拷贝后 start > end 恒为空区间)。
     */
    data class Custom(
        val startDateEpochDay: Long,
        val endDateEpochDay: Long,
    ) : MessageSearchTimeRange

    /** 区间下界(含;null = 不过滤)。[nowMillis] 仅预置档参与,自定义档忽略。 */
    fun fromInclusiveMillis(nowMillis: Long = System.currentTimeMillis()): Long? = when (this) {
        AllTime -> null
        Last7Days -> nowMillis - DAYS_7_MILLIS
        Last30Days -> nowMillis - DAYS_30_MILLIS
        is Custom -> if (startDateEpochDay > endDateEpochDay) {
            Long.MAX_VALUE
        } else {
            startOfDayMillis(startDateEpochDay)
        }
    }

    /** 区间上界(不含;null = 不过滤)。 */
    fun untilExclusiveMillis(nowMillis: Long = System.currentTimeMillis()): Long? = when (this) {
        AllTime -> null
        Last7Days -> null
        Last30Days -> null
        is Custom -> if (startDateEpochDay > endDateEpochDay) {
            Long.MIN_VALUE
        } else {
            startOfDayMillis(endDateEpochDay + 1L)
        }
    }

    private companion object {
        const val DAYS_7_MILLIS: Long = 7L * 86_400_000L
        const val DAYS_30_MILLIS: Long = 30L * 86_400_000L

        /** epoch-day 的本地零点毫秒(系统默认时区,与 UI 日期口径一致)。 */
        fun startOfDayMillis(epochDay: Long): Long =
            LocalDate.ofEpochDay(epochDay)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
    }
}

/**
 * 一次复合查询的各维集合(每维可空缺,空缺即"该维不过滤")。
 *
 * @property keywords   关键词原文(子串语义;空白 = 不按关键词筛)。实现侧负责 trim
 *                      首尾空白与转义,调用点传原样输入。
 * @property subIds     卡号维:自身订阅 subId 的集合(非空 = 只收该集 SIM 处理的消息;
 *                      空 = 全部卡)。
 * @property direction  方向维(ALL = 不过滤)。
 * @property timeRange  时间维(见 [MessageSearchTimeRange];AllTime = 不过滤)。
 * @property types      类型维(多选;空 = 全部)。
 * @property readStates 已读维(多选;空 = 全部)。
 * @property senderKinds 来源维(多选;空 = 全部)。
 * @property sort       排序方向(默认新→旧;翻转非默认序即构成可检维,见 [hasAnyFacet])。
 */
data class MessageSearchQuery(
    val keywords: String = "",
    val subIds: Set<Int> = emptySet(),
    val direction: MessageSearchDirection = MessageSearchDirection.ALL,
    val timeRange: MessageSearchTimeRange = MessageSearchTimeRange.AllTime,
    val types: Set<MessageContentKind> = emptySet(),
    val readStates: Set<MessageReadState> = emptySet(),
    val senderKinds: Set<MessageSenderKind> = emptySet(),
    val sort: MessageSearchSort = MessageSearchSort.NEWEST_FIRST,
) {
    /** 时间窗下界(含;null = 不过滤,交叉哨兵 = 空区间)。 */
    val fromInclusiveMillis: Long? get() = timeRange.fromInclusiveMillis()

    /** 时间窗上界(不含;null = 不过滤,交叉哨兵 = 空区间)。 */
    val untilExclusiveMillis: Long? get() = timeRange.untilExclusiveMillis()

    /**
     * 是否已有任一可检维被激活(决定结果区 vs 历史面)。排序翻转亦算激活:
     * 用户在未输入关键词时主动翻排序,意图就是看全量按新序排列的结果面,
     * 不应被历史面吞掉(与筛选面板「结果排序」同为用户显式操作)。
     */
    fun hasAnyFacet(): Boolean =
        keywords.isNotBlank() ||
            subIds.isNotEmpty() ||
            direction != MessageSearchDirection.ALL ||
            timeRange != MessageSearchTimeRange.AllTime ||
            types.isNotEmpty() ||
            readStates.isNotEmpty() ||
            senderKinds.isNotEmpty() ||
            sort != MessageSearchSort.NEWEST_FIRST
}

/**
 * 一条命中消息的搜索行(U7 的行投影 + 方向 B 扩展位,取数面与会话页消息流同源但为
 * 跨会话视角)。
 *
 * @property messageId         消息标识(行 id 的字符串化,领域 id 约定同 [Message.id])。
 * @property conversationId    所属会话标识(点击落点:打开该会话页)。
 * @property conversationTitle 会话标题(非自身参与者名,名字三级回退
 *                             full_name → display_destination → normalized_destination,
 *                             与 [ConversationRepository.observeConversationTitle] 同语义;
 *                             逗号连接,单方单名;无参与者 = null,UI 回退)。
 * @property text              命中消息的展示文本:文本部件级聚合(多部件按行拼接,
 *                             同 [Message.text] 口径);无文本部件时回退彩信 mms_subject;
 *                             全无 = null。
 * @property receivedTimestamp 消息本机时刻(毫秒;排序键,同会话页消息流)。
 * @property subId             处理本消息的 SIM(sub_id;messages.self_id → participants 行,
 *                             同 QueueDao.findSubIdForMessage 的取数链);self 未解析的
 *                             行 = null(多为落入默认 self 行或 self 行缺失的历史数据)。
 * @property isOutgoing        方向投影(发件 = true;由 message_status 派生,见
 *                             [MessageSearchDirection.fromStatusLegacyValue];未投影默认
 *                             false = 保守兜底(不猜测,数据层恒投影本位))。
 * @property isRead            已读投影(messages.read;数据层映射,未投影默认 false)。
 * @property hasAttachment     含附件投影(另有非文本部件;未投影默认 false)。
 * @property senderKind        来源投影(CONTACT = 对方有联系人名;SERVICE = 号码型;
 *                             数据层按参与者 full_name 投影,未投影 = null 不猜)。
 * @property unreadCount       本消息在所属会话中的未读同会话计数位(筛选面预留;
 *                             当前数据层不投影,恒 0)。
 */
data class MessageSearchResult(
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String?,
    val text: String?,
    val receivedTimestamp: Long,
    val subId: Int? = null,
    val isOutgoing: Boolean = false,
    val isRead: Boolean = false,
    val hasAttachment: Boolean = false,
    val senderKind: MessageSenderKind? = null,
    val unreadCount: Int = 0,
)
