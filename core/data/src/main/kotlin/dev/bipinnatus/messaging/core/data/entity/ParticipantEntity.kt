package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `participants` 表(phase-2 X1):与 `DatabaseHelper.CREATE_PARTICIPANTS_TABLE_SQL`
 * (DatabaseHelper.java:426-447)逐项对齐。
 *
 * **已登记的映射差异(见 migration-notes/phase2/x1-report.md)**:旧文的表级
 * `UNIQUE (normalized_destination, sub_id) ON CONFLICT FAIL` 在 DDL 内联,SQLite 以匿名
 * 自动索引(sqlite_autoindex_participants_1,origin='u')承载;Room 的 @Entity 无法表达
 * 表级 UNIQUE 及 ON CONFLICT FAIL,改用等列的唯一 @Index(origin='c',冲突解决 ABORT)。
 * 两者对"重复归一化地址+subId"同样抛约束异常,仅多行语句内的回滚粒度有差(FAIL 不回滚
 * 同语句先前已改的行)。唯一列集合的一致性由 SchemaParityTest 按 PRAGMA index_list/
 * index_info 断言。
 *
 * 旧 DEFAULT 哨兵:sub_id → OTHER_THAN_SELF_SUB_ID = -2(ParticipantData.java:51-54,
 * MmsManager.DEFAULT_SUB_ID = -1);sim_slot_id → INVALID_SLOT_ID = -1;
 * contact_id → PARTICIPANT_CONTACT_ID_NOT_RESOLVED = -1。lookup_key 旧类型 `STRING`
 * (SQLite 亲和性规则落到 NUMERIC,用 typeAffinity 对齐,见字段注释)。
 */
@Entity(
    tableName = "participants",
    indices = [
        // 对齐旧文表级 UNIQUE (normalized_destination, sub_id) ON CONFLICT FAIL。
        Index(
            name = "index_participants_normalized_destination_sub_id",
            value = ["normalized_destination", "sub_id"],
            unique = true,
        ),
    ],
)
data class ParticipantEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    /** Self 参与者的订阅 id;非自身 = -2(OTHER_THAN_SELF_SUB_ID)。旧 `INT DEFAULT(-2)`。 */
    @ColumnInfo(name = "sub_id", defaultValue = "-2")
    val subId: Int? = null,
    /** Self 的 SIM 槽位;无对应槽位 = -1(INVALID_SLOT_ID)。旧 `INT DEFAULT(-1)`。 */
    @ColumnInfo(name = "sim_slot_id", defaultValue = "-1")
    val simSlotId: Int? = null,
    /** 规范化地址(E.164 形态),屏蔽/匹配锚点;与 sub_id 联合唯一(见类注释)。 */
    @ColumnInfo(name = "normalized_destination")
    val normalizedDestination: String? = null,
    @ColumnInfo(name = "send_destination")
    val sendDestination: String? = null,
    @ColumnInfo(name = "display_destination")
    val displayDestination: String? = null,
    @ColumnInfo(name = "full_name")
    val fullName: String? = null,
    @ColumnInfo(name = "first_name")
    val firstName: String? = null,
    @ColumnInfo(name = "profile_photo_uri")
    val profilePhotoUri: String? = null,
    /** 哨兵 -1 = 未解析(ParticipantData.java:60;-2 = NOT_FOUND,:61)。旧 `INT DEFAULT( -1 )`。 */
    @ColumnInfo(name = "contact_id", defaultValue = "-1")
    val contactId: Long? = null,
    /** 旧类型 `STRING`:按 SQLite 亲和性规则本落到 NUMERIC,但 Room 的 typeAffinity 只支持
     *  TEXT/INTEGER/REAL/BLOB,NUMERIC 不可表达 → 以 TEXT 承载并登记差异(lookup key 恒为
     *  非数字串,NUMERIC/TEXT 亲和对其存储类别无差;SchemaParityTest 对该列豁免亲和断言)。 */
    @ColumnInfo(name = "lookup_key")
    val lookupKey: String? = null,
    /** 0/1。 */
    @ColumnInfo(name = "blocked", defaultValue = "0")
    val blocked: Int? = null,
    /** 仅 Self 参与者有效。 */
    @ColumnInfo(name = "subscription_name")
    val subscriptionName: String? = null,
    /** 仅 Self 参与者有效。 */
    @ColumnInfo(name = "subscription_color", defaultValue = "0")
    val subscriptionColor: Int? = null,
    @ColumnInfo(name = "contact_destination")
    val contactDestination: String? = null,
)
