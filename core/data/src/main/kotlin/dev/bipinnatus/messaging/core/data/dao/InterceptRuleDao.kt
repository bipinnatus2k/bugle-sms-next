package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.bipinnatus.messaging.core.data.entity.InterceptCodeRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptExemptRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSpamRuleEntity
import kotlinx.coroutines.flow.Flow

/**
 * 拦截规则 DAO(u10):三张自定义规则表的 CRUD 面与活流(缓存收集 + 规则屏读面)。
 * 语义/分域见 [dev.bipinnatus.messaging.core.domain.InterceptRulesSource] KDoc。
 */
@Dao
interface InterceptRuleDao {

    @Query("SELECT * FROM intercept_code_rules ORDER BY _id ASC")
    fun observeCodeRules(): Flow<List<InterceptCodeRuleEntity>>

    @Query("SELECT * FROM intercept_spam_rules ORDER BY _id ASC")
    fun observeSpamRules(): Flow<List<InterceptSpamRuleEntity>>

    /** u14 负规则豁免词流(缓存第四流 + 规则屏读面)。 */
    @Query("SELECT * FROM intercept_exempt_rules ORDER BY _id ASC")
    fun observeExemptRules(): Flow<List<InterceptExemptRuleEntity>>

    @Query("SELECT * FROM intercept_sender_rules ORDER BY _id ASC")
    fun observeSenderRules(): Flow<List<InterceptSenderRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCodeRule(entity: InterceptCodeRuleEntity): Long

    @Query("DELETE FROM intercept_code_rules WHERE _id = :id")
    suspend fun deleteCodeRule(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpamRule(entity: InterceptSpamRuleEntity): Long

    @Query("DELETE FROM intercept_spam_rules WHERE _id = :id")
    suspend fun deleteSpamRule(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExemptRule(entity: InterceptExemptRuleEntity): Long

    @Query("DELETE FROM intercept_exempt_rules WHERE _id = :id")
    suspend fun deleteExemptRule(id: Long)

    /** 目的地 UNIQUE 键:同串覆写 allow(REPLACE 语义)。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSenderRule(entity: InterceptSenderRuleEntity)

    @Query("DELETE FROM intercept_sender_rules WHERE destination = :destination")
    suspend fun deleteSenderRule(destination: String)
}
