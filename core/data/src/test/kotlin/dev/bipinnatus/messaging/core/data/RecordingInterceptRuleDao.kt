package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.InterceptRuleDao
import dev.bipinnatus.messaging.core.data.entity.InterceptCodeRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSpamRuleEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * u10 收尾测试替身:发送人流可推 + 写面记录(缓存/R 仓库测试共用,不触 Room)。
 */
internal class RecordingInterceptRuleDao : InterceptRuleDao {

    val senders = MutableStateFlow<List<InterceptSenderRuleEntity>>(emptyList())
    val inserted = mutableListOf<InterceptSenderRuleEntity>()
    val deleted = mutableListOf<String>()

    override fun observeCodeRules(): Flow<List<InterceptCodeRuleEntity>> = emptyFlow()

    override fun observeSpamRules(): Flow<List<InterceptSpamRuleEntity>> = emptyFlow()

    override fun observeSenderRules(): Flow<List<InterceptSenderRuleEntity>> = senders

    override suspend fun insertCodeRule(entity: InterceptCodeRuleEntity): Long = 0L

    override suspend fun deleteCodeRule(id: Long) = Unit

    override suspend fun insertSpamRule(entity: InterceptSpamRuleEntity): Long = 0L

    override suspend fun deleteSpamRule(id: Long) = Unit

    override suspend fun insertSenderRule(entity: InterceptSenderRuleEntity) {
        inserted += entity
    }

    override suspend fun deleteSenderRule(destination: String) {
        deleted += destination
    }
}
