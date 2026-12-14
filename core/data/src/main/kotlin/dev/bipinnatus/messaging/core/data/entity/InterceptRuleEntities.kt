package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * `intercept_code_rules` 表(u10):自定义验证码规则(关键词门 + 候选正则成对,
 * 可选发件人限定)。语义见 [dev.bipinnatus.messaging.core.domain.CustomCodeRule]。
 */
@Entity(tableName = "intercept_code_rules")
data class InterceptCodeRuleEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "keyword")
    val keyword: String,
    @ColumnInfo(name = "candidate_regex")
    val candidateRegex: String,
    /** null = 任意发件人。 */
    @ColumnInfo(name = "sender_pattern")
    val senderPattern: String? = null,
)

/**
 * `intercept_spam_rules` 表(u10):自定义垃圾规则(关键词或正则 + 强/弱档)。
 * 语义见 [dev.bipinnatus.messaging.core.domain.CustomSpamRule]。
 */
@Entity(tableName = "intercept_spam_rules")
data class InterceptSpamRuleEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "pattern")
    val pattern: String,
    @ColumnInfo(name = "is_regex")
    val isRegex: Boolean,
    /** 1 = 弱(双发才拦)/ 2 = 强(单发即拦)。 */
    @ColumnInfo(name = "weight")
    val weight: Int,
)

/**
 * `intercept_exempt_rules` 表(u14):负规则/豁免词(关键词或正则,命中强豁免)。
 * 语义见 [dev.bipinnatus.messaging.core.domain.CustomExemptRule]。
 */
@Entity(tableName = "intercept_exempt_rules")
data class InterceptExemptRuleEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "pattern")
    val pattern: String,
    @ColumnInfo(name = "is_regex")
    val isRegex: Boolean,
)

/**
 * `intercept_sender_rules` 表(u10):发件人白/黑名单(键 = **归一化地址**——
 * u10 收尾起写路径统一归一,UNIQUE 索引对同发件人的格式变体保持覆写语义;
 * 收尾前落库的原始串仍可读/可删,匹配表合并处白优先)。语义见
 * [dev.bipinnatus.messaging.core.domain.SenderRule]。
 */
@Entity(
    tableName = "intercept_sender_rules",
    indices = [
        androidx.room.Index(
            name = "index_intercept_sender_rules_destination",
            value = ["destination"],
            unique = true,
        ),
    ],
)
data class InterceptSenderRuleEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "destination")
    val destination: String,
    /** true = 白(不再拦)/ false = 黑(必拦)。 */
    @ColumnInfo(name = "allow")
    val allow: Boolean,
)
