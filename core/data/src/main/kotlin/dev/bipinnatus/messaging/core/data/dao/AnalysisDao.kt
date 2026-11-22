package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.bipinnatus.messaging.core.data.entity.MessageAnalysisEntity

/**
 * 消息分析侧表 DAO(u9 T2):接收门禁链的写入面 + 翻案面。
 *
 * **排除谓词不在此**(它在消费查询的 LEFT JOIN 里内联,四处同串——
 * [NotificationDao.unreadMessages] 与 [ConversationDao] 消息流三读,谓词常量在本文件
 * 顶部;U7-b 全序契约:三处消息流读必须同一条谓词,漏一处即搜索锚错位)。门禁
 * 语义锚 = intercepted 位(verdict 纯观测),理由见 [MessageAnalysisEntity] KDoc。
 */
@Dao
interface AnalysisDao {

    /**
     * 落一条分析行([ReceiveSmsUseCase][dev.bipinnatus.messaging.core.data.receive
     * .ReceiveSmsUseCase] 事务内调用,与消息行原子)。REPLACE:同 message_id 重写
     * (翻案/复分析幂等)。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnalysis(entity: MessageAnalysisEntity)

    /**
     * 「不是垃圾」翻案(u9 T4):verdict 修订 CLEAN + intercepted 清零(判定经人工
     * 否决,门禁面同步撤销);调用方负责补推会话元数据(该消息回到会话流/列表面)。
     */
    @Query(
        "UPDATE message_analysis SET spam_verdict = 'CLEAN', intercepted = 0 " +
            "WHERE message_id = :messageId",
    )
    suspend fun markNotSpam(messageId: Long)

    /** 翻案前的判定读(垃圾箱屏确认对话的语义源;无行 = 未分析)。 */
    @Query("SELECT spam_verdict FROM message_analysis WHERE message_id = :messageId")
    suspend fun spamVerdictOf(messageId: Long): String?
}

/**
 * 消息流/通知读面的 **message_analysis LEFT JOIN**(u9):无行 = 未分析 = 不排除
 * (开关关闭/存量行天然不拦)。SQL 片段常量,@Query 字符串编译期拼接。
 */
const val MESSAGE_ANALYSIS_EXCLUSION_JOIN: String =
    "LEFT JOIN message_analysis ma ON ma.message_id = messages._id"

/**
 * **拦截排除谓词**(u9,与 [MESSAGE_ANALYSIS_EXCLUSION_JOIN] 配对):门禁语义锚 =
 * intercepted 位(SPAM 判定但未拦截的行不排除——开关关/翻案后的回流语义)。
 */
const val SPAM_EXCLUSION_PREDICATE: String =
    " AND (ma.intercepted IS NULL OR ma.intercepted = 0)"
