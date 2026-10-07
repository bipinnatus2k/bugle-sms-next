package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `messages` 表(phase-2 X1):与 `DatabaseHelper.CREATE_MESSAGES_TABLE_SQL`
 * (DatabaseHelper.java:254-281)逐项对齐。
 *
 * 外键(3 个,按 DDL):
 *  - conversation_id → conversations._id ON DELETE CASCADE;
 *  - sender_id → participants._id ON DELETE SET NULL;
 *  - self_id → participants._id ON DELETE SET NULL。
 *  (旧文未写 ON UPDATE,SQLite 缺省即 NO ACTION;Room 会显式写出
 *  `ON UPDATE NO ACTION`,语义相同,PRAGMA foreign_key_list 两侧一致——见 SchemaParityTest。)
 *
 * 索引(2 个,沿用旧名):`index_messages_sort`(复合:conversation_id, message_status,
 * received_timestamp;DatabaseHelper.java:284-288)与 `index_messages_status_seen`
 * (message_status, seen;:290-293)。
 */
@Entity(
    tableName = "messages",
    // FK 列(sender_id/self_id)不建索引:旧 DDL 索引全集(index_messages_sort/_status_seen,
    // DatabaseHelper.java:614-622)无此二列——Room KSP 的 FK-index advisory 登记不采纳
    // (schema parity 纪律,加索引 = schema 版本变更另票)。
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["_id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ParticipantEntity::class,
            parentColumns = ["_id"],
            childColumns = ["sender_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = ParticipantEntity::class,
            parentColumns = ["_id"],
            childColumns = ["self_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(
            name = "index_messages_sort",
            value = ["conversation_id", "message_status", "received_timestamp"],
        ),
        Index(
            name = "index_messages_status_seen",
            value = ["message_status", "seen"],
        ),
    ],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long? = null,
    /** 发送方参与者(收到的消息=对方,发出的消息=self)。旧列 `sender_id`。 */
    @ColumnInfo(name = "sender_id")
    val senderParticipantId: Long? = null,
    @ColumnInfo(name = "sent_timestamp", defaultValue = "0")
    val sentTimestamp: Long? = null,
    @ColumnInfo(name = "received_timestamp", defaultValue = "0")
    val receivedTimestamp: Long? = null,
    /** 旧 `MessageData.PROTOCOL_*`(0/1/2,草稿 -1)。 */
    @ColumnInfo(name = "message_protocol", defaultValue = "0")
    val protocol: Int? = null,
    /** 旧 `MessageData.BUGLE_STATUS_*`(见 core/domain MessageState)。 */
    @ColumnInfo(name = "message_status", defaultValue = "0")
    val status: Int? = null,
    @ColumnInfo(name = "seen", defaultValue = "0")
    val seen: Int? = null,
    @ColumnInfo(name = "read", defaultValue = "0")
    val read: Int? = null,
    @ColumnInfo(name = "sms_message_uri")
    val smsMessageUri: String? = null,
    @ColumnInfo(name = "sms_priority", defaultValue = "0")
    val smsPriority: Int? = null,
    /** C2 起为 Long(旧 MessageData.mSmsMessageSize 为 long、bindLong 全值落库;
     *  INTEGER 亲和/schema 不变)。 */
    @ColumnInfo(name = "sms_message_size", defaultValue = "0")
    val smsMessageSize: Long? = null,
    @ColumnInfo(name = "mms_subject")
    val mmsSubject: String? = null,
    @ColumnInfo(name = "mms_transaction_id")
    val mmsTransactionId: String? = null,
    @ColumnInfo(name = "mms_content_location")
    val mmsContentLocation: String? = null,
    /** 旧 mMmsExpiry = telephony exp(秒)× 1000(DatabaseMessages.java:358)——毫秒值
     *  超出 Int 位宽(exp ≳ 24.8 天即溢出),C2 起以 Long 承载(旧 bindLong 同型;
     *  INTEGER 亲和/schema 不变)。 */
    @ColumnInfo(name = "mms_expiry", defaultValue = "0")
    val mmsExpiry: Long? = null,
    /** RESPONSE_STATUS/RETRIEVE_STATUS 原始码。旧列 `raw_status`。 */
    @ColumnInfo(name = "raw_status", defaultValue = "0")
    val rawTelephonyStatus: Int? = null,
    /** 处理本消息的订阅(Self)对应的参与者。旧列 `self_id`。 */
    @ColumnInfo(name = "self_id")
    val selfParticipantId: Long? = null,
    /** 0 = 未处于重试等待(哨兵,存疑点 7)。 */
    @ColumnInfo(name = "retry_start_timestamp", defaultValue = "0")
    val retryStartTimestamp: Long? = null,
)
