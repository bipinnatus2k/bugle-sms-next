package dev.bipinnatus.messaging.core.domain

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

/**
 * 短信/彩信的**复合搜索**仓库(U7)。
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
 *  - **复合 = 各维 AND**:[MessageSearchQuery.keywords] 与 [MessageSearchQuery.subIds]
 *    同时给足才命中的是交集;单给一个 = 只按该维筛。
 *  - **排序**新→旧(按消息本机时刻接收/创建时间;分页窗口在实现侧 LIMIT/OFFSET),
 *    键一为接收时刻、键二为行 id(固定全序,[PagingData] 的 LIMIT/OFFSET 窗口
 *    依赖全序防跨页重排)。
 *  - 两维全空 = 无可检维:发**空流**(UI 显示提示态,不展示全部消息浏览面)。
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
 * 一次复合查询的各维集合(每维可空缺,空缺即"该维不过滤")。
 *
 * @property keywords 关键词原文(子串语义;空白 = 不按关键词筛)。实现侧负责 trim
 *                    首尾空白与转义,调用点传原样输入。
 * @property subIds   卡号维:自身订阅 subId 的集合(非空 = 只收该集 SIM 处理的消息;
 *                    空 = 全部卡)。
 */
data class MessageSearchQuery(
    val keywords: String = "",
    val subIds: Set<Int> = emptySet(),
)

/**
 * 一条命中消息的搜索行(U7 的行投影,取数面与会话页消息流同源但为跨会话视角)。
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
 */
data class MessageSearchResult(
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String?,
    val text: String?,
    val receivedTimestamp: Long,
    val subId: Int? = null,
)
