/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.InterceptRuleDao
import dev.bipinnatus.messaging.core.data.entity.InterceptCodeRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptExemptRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSpamRuleEntity
import dev.bipinnatus.messaging.core.data.intercept.interceptSenderRuleMap
import dev.bipinnatus.messaging.core.data.intercept.normalizeSenderDestination
import dev.bipinnatus.messaging.core.domain.CustomCodeRule
import dev.bipinnatus.messaging.core.domain.CustomExemptRule
import dev.bipinnatus.messaging.core.domain.CustomSpamRule
import dev.bipinnatus.messaging.core.domain.InterceptRuleRepository
import dev.bipinnatus.messaging.core.domain.InterceptRulesSource
import dev.bipinnatus.messaging.core.domain.SenderVerdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 三张拦截规则表的内存快照(u10):门禁/分析器消费的 **O(1) 同步读**(票面 §1.2:
 * 门禁不查库——发件人量级百级,全量内存 + 写路径同步刷)。`@Volatile` 读写 = 单写者
 * (repo scope 单线程收集)+ 多读者(接收线程/D1)的安全形态。
 */
class InterceptRulesSnapshot(
    val codeRules: List<CustomCodeRule>,
    val spamRules: List<CustomSpamRule>,
    /** destination → allow(白 true);查无 = null(NEUTRAL)。 */
    val senderRules: Map<String, Boolean>,
    /** u14 负规则豁免词表(空 = 无豁免)。 */
    val exemptRules: List<CustomExemptRule> = emptyList(),
)

/**
 * [InterceptRulesSource] 缓存实现 + 三流启动收集(u10):装配即启动(scope = 单例
 * SupervisorJob),每流失效即重算快照。写面([InterceptRuleRepositoryImpl])落库后
 * 无需手动刷——Room 失效链重发 Flow 即重算(缓存与库经同一条失效驱动,无双真相)。
 */
class InterceptRulesCache(
    private val dao: InterceptRuleDao,
) : InterceptRulesSource {

    @Volatile
    private var snapshot: InterceptRulesSnapshot =
        InterceptRulesSnapshot(emptyList(), emptyList(), emptyMap(), emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        scope.launch {
            dao.observeCodeRules().map { rows ->
                rows.map {
                    CustomCodeRule(it.id, it.keyword, it.candidateRegex, it.senderPattern)
                }
            }.collect { codeRules ->
                publish(codeRules = codeRules)
            }
        }
        scope.launch {
            dao.observeSpamRules().map { rows ->
                rows.map {
                    CustomSpamRule(it.id, it.pattern, it.isRegex, it.weight)
                }
            }.collect { spamRules ->
                publish(spamRules = spamRules)
            }
        }
        // u14:豁免词独立协程收集(同 spam 流隔离纪律——顺序 combine 会饿死后续流)。
        scope.launch {
            dao.observeExemptRules().map { rows ->
                rows.map {
                    CustomExemptRule(it.id, it.pattern, it.isRegex)
                }
            }.collect { exemptRules ->
                publish(exemptRules = exemptRules)
            }
        }
        scope.launch {
            dao.observeSenderRules().collect { rows ->
                // u10 收尾:键归一化 + 白优先合并(跨形态重复见 [interceptSenderRuleMap])。
                publish(senderRules = interceptSenderRuleMap(rows))
            }
        }
    }

    /** 局部更新:仅覆写给定面,其余面沿用当前快照(四流各自失效互不重置)。
     *  synchronized = 读改写原子化(rev.1):@Volatile 只保可见性,多 collector 并发
     *  publish 时后者会整快照覆盖前者——锁住 RMW 消除丢失更新(code-review rev.1)。 */
    private fun publish(
        codeRules: List<CustomCodeRule>? = null,
        spamRules: List<CustomSpamRule>? = null,
        senderRules: Map<String, Boolean>? = null,
        exemptRules: List<CustomExemptRule>? = null,
    ) {
        synchronized(this) {
            val current = snapshot
            snapshot = InterceptRulesSnapshot(
                codeRules = codeRules ?: current.codeRules,
                spamRules = spamRules ?: current.spamRules,
                senderRules = senderRules ?: current.senderRules,
                exemptRules = exemptRules ?: current.exemptRules,
            )
        }
    }

    override fun codeRules(): List<CustomCodeRule> = snapshot.codeRules

    override fun spamRules(): List<CustomSpamRule> = snapshot.spamRules

    override fun exemptRules(): List<CustomExemptRule> = snapshot.exemptRules

    /** 白优先于黑(归一化键合并已显式落实;此处再守护单键语义)。
     *  空表短路:规则库为空(常见态)时接收线程零号码解析成本。 */
    override fun senderVerdict(destination: String): SenderVerdict {
        val rules = snapshot.senderRules
        if (rules.isEmpty()) return SenderVerdict.NEUTRAL
        return when (rules[normalizeSenderDestination(destination)]) {
            true -> SenderVerdict.ALLOW
            false -> SenderVerdict.DENY
            null -> SenderVerdict.NEUTRAL
        }
    }
}

/**
 * [InterceptRuleRepository] 实现(u10):DAO 直写 + 映射。规则屏/翻案/标垃圾动作
 * 的落点;缓存刷新经 Room 失效链自动完成(见 [InterceptRulesCache])。
 */
class InterceptRuleRepositoryImpl(
    private val dao: InterceptRuleDao,
) : InterceptRuleRepository {

    override fun observeCodeRules(): Flow<List<CustomCodeRule>> =
        dao.observeCodeRules().map { rows ->
            rows.map { CustomCodeRule(it.id, it.keyword, it.candidateRegex, it.senderPattern) }
        }

    override fun observeSpamRules(): Flow<List<CustomSpamRule>> =
        dao.observeSpamRules().map { rows ->
            rows.map { CustomSpamRule(it.id, it.pattern, it.isRegex, it.weight) }
        }

    override fun observeExemptRules(): Flow<List<CustomExemptRule>> =
        dao.observeExemptRules().map { rows ->
            rows.map { CustomExemptRule(it.id, it.pattern, it.isRegex) }
        }

    override fun observeSenderRules(): Flow<List<dev.bipinnatus.messaging.core.domain.SenderRule>> =
        dao.observeSenderRules().map { rows ->
            rows.map { dev.bipinnatus.messaging.core.domain.SenderRule(it.id, it.destination, it.allow) }
        }

    override suspend fun addCodeRule(
        keyword: String,
        candidateRegex: String,
        senderPattern: String?,
    ): Long = withContext(Dispatchers.IO) {
        dao.insertCodeRule(
            InterceptCodeRuleEntity(
                keyword = keyword,
                candidateRegex = candidateRegex,
                senderPattern = senderPattern?.takeIf { it.isNotBlank() },
            ),
        )
    }

    override suspend fun removeCodeRule(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteCodeRule(id)
    }

    override suspend fun addSpamRule(pattern: String, isRegex: Boolean, weight: Int): Long =
        withContext(Dispatchers.IO) {
            dao.insertSpamRule(
                InterceptSpamRuleEntity(pattern = pattern, isRegex = isRegex, weight = weight),
            )
        }

    override suspend fun removeSpamRule(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteSpamRule(id)
    }

    /** u14:豁免词新增(关键词/正则同表,isRegex 分形态)。 */
    override suspend fun addExemptRule(pattern: String, isRegex: Boolean): Long =
        withContext(Dispatchers.IO) {
            dao.insertExemptRule(
                InterceptExemptRuleEntity(pattern = pattern, isRegex = isRegex),
            )
        }

    override suspend fun removeExemptRule(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteExemptRule(id)
    }

    override suspend fun setSenderRule(destination: String, allow: Boolean) =
        withContext(Dispatchers.IO) {
            // u10 收尾:写路径归一化——同发件人的格式变体落同一个 UNIQUE 键。
            dao.insertSenderRule(
                InterceptSenderRuleEntity(
                    destination = normalizeSenderDestination(destination),
                    allow = allow,
                ),
            )
        }

    override suspend fun removeSenderRule(destination: String) = withContext(Dispatchers.IO) {
        // 双形态删除:新写路径落归一化键;u10 前落库的原始串行也要可删(规则屏
        // 展示的是库内原值,删除按展示串路由)。
        dao.deleteSenderRule(destination)
        val normalized = normalizeSenderDestination(destination)
        if (normalized != destination) dao.deleteSenderRule(normalized)
    }
}
