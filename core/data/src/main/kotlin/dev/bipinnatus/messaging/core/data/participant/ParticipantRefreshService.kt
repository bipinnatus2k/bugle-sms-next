package dev.bipinnatus.messaging.core.data.participant

import android.content.Context
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant

/**
 * 参与者批量刷新服务(S6/C5;旧 `src/com/android/messaging/datamodel/ParticipantRefresh.java`
 * 的批量面移植,下称 旧:行号)。单参与者行级刷新委托 [ParticipantRefresher](C4 切片);
 * 本类承接:
 *  - [refreshParticipants] = 旧 refreshParticipants(:197-287):权限门 → FULL 复位变更标记 →
 *    FULL/SELF_ONLY 先刷 self 名册 → 逐参与者刷新 + 行更新 → 变更参与者的会话名/头像重算;
 *  - [refreshSelfParticipantList] = 旧 :330-381:每个活跃 SIM 一行 self(缺则建)+ 槽位/色/名
 *    回写 + 非活跃 self 复位 + 会话 self id 回退默认;
 *  - [refreshConversationSelfIds] = 旧 :675-694:持非活跃 self 的会话切回默认 self;
 *  - 变更标记(DataStore):旧 ContactContentObserver.mContactChanged 的持久化形态,
 *    由 di 的 ParticipantRefreshAccess 消费(refreshParticipantsIfNeeded)。
 *
 * **登记差异(C5 报告)**:旧刷新尾部的 provider 播发(notifyAllParticipantsChanged/
 * notifyAllMessagesChanged/逐会话 notifyXxx,:282-286/:666-668/:712-714)与逐会话 self id
 * 本地广播(:668)不移植——新栈直写 Room,失效追踪器自动驱动 Compose Flow(与 C2 差异 2
 * 同一裁决);无活动订阅时旧 "NOT IN ()" 的 SQL 语法错(旧 :370-373 空集边界)改为跳过
 * 复位语句(该边界 = 无活跃订阅,下次订阅上线时 self 名册刷新会带默认订阅重新回写;
 * 崩溃面消除);旧逐行/逐会话独立事务并入单事务(等价或更优)。
 */
class ParticipantRefreshService(
    private val context: Context,
    private val database: BugleDatabase,
    private val dataStore: MessagingDataStore,
    /** 行级刷新器(与接收链/同步编排器共享同一实例)。 */
    private val refresher: ParticipantRefresher,
    /** 会话名/头像与 self id 切换的落库面(编排器同源实现;网关仅满足其构造)。 */
    gateway: dev.bipinnatus.messaging.core.domain.TelephonySmsGateway,
    /** 系统默认 SMS 订阅 id(旧 PhoneUtils.getDefaultSmsSubscriptionId)。 */
    private val defaultSmsSubscriptionId: () -> Int = {
        android.telephony.SmsManager.getDefaultSmsSubscriptionId()
    },
    /** 活跃订阅信息源(旧 PhoneUtils.getActiveSubscriptionInfoList,PhoneUtils.java:662-668)。 */
    private val activeSubscriptionInfoList: () -> List<SubscriptionInfo> = {
        try {
            context.getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    },
) {

    private val db get() = database.openHelper.writableDatabase

    private val conversationOrchestrator = SyncConversationOrchestrator(database, gateway)

    /** 联系人变更标记(DataStore;旧 mContactChanged 的持久化腿)。 */
    suspend fun isParticipantRefreshNeeded(): Boolean = dataStore.isParticipantRefreshNeeded()

    suspend fun setParticipantRefreshNeeded(value: Boolean) =
        dataStore.setParticipantRefreshNeeded(value)

    /**
     * 批量刷新(旧 refreshParticipants :197-287 的 1:1)。
     * @return 实际刷新的参与者行数(测试/诊断面;旧仅日志)。
     */
    fun refreshParticipants(refreshMode: Int): Int {
        require(refreshMode in ParticipantRefresher.RefreshMode.FULL..
            ParticipantRefresher.RefreshMode.SELF_ONLY) // 旧 :198 Assert.inRange
        // 旧 :211-214:联系人或电话权限缺失 → 整体跳过。
        if (!hasReadContactsPermission() || !hasPhonePermission()) {
            return 0
        }

        if (refreshMode == ParticipantRefresher.RefreshMode.FULL) {
            // 旧 :216-220:开场即复位,防重复全量(内存镜像由调用方 ParticipantRefreshAccess 复位)。
            kotlinx.coroutines.runBlocking { setParticipantRefreshNeeded(false) }
        }
        if (refreshMode == ParticipantRefresher.RefreshMode.FULL ||
            refreshMode == ParticipantRefresher.RefreshMode.SELF_ONLY
        ) {
            refreshSelfParticipantList() // 旧 :222-224
        }

        // 旧 :226-240:增量刷未解析(contact_id = -1);self-only 刷非 -2;全量无过滤。
        val selection = when (refreshMode) {
            ParticipantRefresher.RefreshMode.INCREMENTAL ->
                "contact_id = " + SyncParticipant.CONTACT_ID_NOT_RESOLVED

            ParticipantRefresher.RefreshMode.SELF_ONLY ->
                "sub_id != " + SyncParticipant.OTHER_THAN_SELF_SUB_ID

            else -> null
        }

        val changedParticipants = ArrayList<Long>()
        var selfUpdated = false
        kotlinx.coroutines.runBlocking {
        database.withTransaction {
            // 旧 :246-247 的 ParticipantsQuery.PROJECTION 查询(+_id 供行更新;selection 为
            // 本类常量,内联拼接与旧 String 形态同源)。
            val selectionSql = if (selection == null) "" else " WHERE $selection"
            val projection = (PARTICIPANT_PROJECTION + "_id").joinToString(", ")
            db.query("SELECT $projection FROM participants$selectionSql").use { cursor ->
                while (cursor.moveToNext()) {
                    try {
                        val participantId = cursor.getLong(cursor.getColumnIndexOrThrow("_id"))
                        val participantData = SyncParticipant.fromRow(cursor)
                        val refreshed = refresher.refreshParticipant(participantData)
                        if (refreshed !== participantData) {
                            if (refreshed.isSelf) {
                                selfUpdated = true
                            }
                            updateParticipant(refreshed, participantId) // 旧 :258
                            changedParticipants.add(participantId) // 旧 :260
                        }
                    } catch (exception: Exception) {
                        // Failure to update one participant shouldn't cancel the entire refresh.
                        // (旧 :262-267)
                        Log.e(TAG, "ParticipantRefresh: Failed to update participant", exception)
                    }
                }
            }

            // 旧 :279-281:变更参与者的会话名/头像重算。
            if (changedParticipants.isNotEmpty()) {
                refreshConversationsForParticipants(changedParticipants)
            }
        }
        }
        // 旧 :282-286 的 selfUpdated provider 播发不移植(Room Flow;类 KDoc 差异)。
        return changedParticipants.size
    }

    /** 仅 self 刷新(旧 refreshSelfParticipants :152-156 的消费入口)。 */
    fun refreshSelfParticipants(): Int =
        refreshParticipants(ParticipantRefresher.RefreshMode.SELF_ONLY)

    /**
     * self 名册刷新(旧 refreshSelfParticipantList :330-381):活跃 SIM 逐一保证 self 行
     * (缺则按旧 CREATE_SELF_PARTICIPANT_SQL 形态建,DatabaseHelper.java:455-458)→
     * 槽位/色/名回写(默认订阅额外映射到默认 self,:353-357)→ 非活跃 self 复位(:370-373)
     * → 会话 self id 回退默认(:378-381)。
     */
    fun refreshSelfParticipantList() {
        val subInfoRecords = activeSubscriptionInfoList()
        kotlinx.coroutines.runBlocking {
        database.withTransaction {
            val existingSubIds = HashSet<Int>()
            db.query(
                "SELECT sub_id FROM participants WHERE sub_id != ?",
                arrayOf(SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    existingSubIds.add(cursor.getInt(0))
                }
            }

            val activeSubscriptionIdToRecordMap = LinkedHashMap<Int, SubscriptionInfo>()
            for (subInfoRecord in subInfoRecords) {
                val subId = subInfoRecord.subscriptionId
                // If its a new subscription, add it to the database.(旧 :344-350)
                if (!existingSubIds.contains(subId)) {
                    db.execSQL("INSERT INTO participants ( sub_id ) VALUES ( $subId )")
                    existingSubIds.add(subId)
                }
                activeSubscriptionIdToRecordMap[subId] = subInfoRecord
                if (subId == defaultSmsSubscriptionId()) {
                    // This is the system default subscription, so update the default self.(:353-357)
                    activeSubscriptionIdToRecordMap[SyncParticipant.DEFAULT_SELF_SUB_ID] = subInfoRecord
                }
            }

            // For subscriptions already in the database, refresh SIM_SLOT_ID.(旧 :361-369)
            for ((subId, record) in activeSubscriptionIdToRecordMap) {
                val displayName = android.database.DatabaseUtils.sqlEscapeString(
                    record.displayName?.toString() ?: "",
                )
                db.execSQL(
                    "UPDATE participants SET sim_slot_id = " + record.simSlotIndex +
                        ", subscription_color = " + record.iconTint +
                        ", subscription_name = " + displayName +
                        " WHERE sub_id = " + subId,
                )
            }
            if (activeSubscriptionIdToRecordMap.isNotEmpty()) {
                // 旧 :370-373:非活跃 self 复位(空集边界修正见类 KDoc 差异)。
                db.execSQL(
                    "UPDATE participants SET sim_slot_id = " + SyncParticipant.INVALID_SLOT_ID +
                        ", subscription_color = " + PARTICIPATION_COLOR_TRANSPARENT +
                        ", subscription_name = ''" +
                        " WHERE sub_id NOT IN (" +
                        activeSubscriptionIdToRecordMap.keys.joinToString(", ") + ")",
                )
            }
        }
        }
        // Fix up conversation self ids...(旧 :378-381)
        refreshConversationSelfIds()
    }

    /**
     * 会话 self id 回退(旧 refreshConversationSelfIds :675-694):持非活跃 self 的会话
     * 切回默认 self(默认 self 行缺失时按旧 getOrCreateSelf 语义补建,含刷新)。
     */
    fun refreshConversationSelfIds() {
        val inactiveSelfIds = ArrayList<Long>()
        db.query(
            "SELECT _id FROM participants WHERE sim_slot_id = ? AND sub_id != ?",
            arrayOf(
                SyncParticipant.INVALID_SLOT_ID.toString(),
                SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString(),
            ),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                inactiveSelfIds.add(cursor.getLong(0))
            }
        }
        if (inactiveSelfIds.isEmpty()) {
            return
        }
        val conversationsToRefresh = ArrayList<Long>()
        val placeholders = inactiveSelfIds.joinToString(", ") { "?" }
        db.query(
            "SELECT _id FROM conversations WHERE current_self_id IN ($placeholders)",
            inactiveSelfIds.map { it.toString() }.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                conversationsToRefresh.add(cursor.getLong(0))
            }
        }
        if (conversationsToRefresh.isEmpty()) {
            return
        }
        val defaultSelfId = getOrCreateDefaultSelfId() ?: return
        kotlinx.coroutines.runBlocking {
        database.withTransaction {
            for (conversationId in conversationsToRefresh) {
                // 旧 updateConversationSelfId(:653-669):目标 self 有效才落列;其 provider
                // 播发与本地广播不移植(Room Flow,类 KDoc 差异)。
                conversationOrchestrator.updateConversationSelfIdInTransaction(
                    conversationId, defaultSelfId,
                )
            }
        }
        }
    }

    /**
     * 变更参与者的会话名/头像重算(旧 refreshConversationsForParticipants :1684-1695 +
     * refreshConversation :1700-1715 的落库半边;provider 播发不移植)。
     */
    private fun refreshConversationsForParticipants(participantIds: List<Long>) {
        val conversationIds = HashSet<Long>()
        val placeholders = participantIds.joinToString(", ") { "?" }
        db.query(
            "SELECT conversation_id FROM conversation_participants " +
                "WHERE participant_id IN ($placeholders)",
            participantIds.map { it.toString() }.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                conversationIds.add(cursor.getLong(0))
            }
        }
        for (conversationId in conversationIds) {
            // 旧 :1705-1707(每会话独立事务;此处并入外层单事务,等价)。
            conversationOrchestrator.updateConversationNameAndAvatarInTransaction(conversationId)
        }
    }

    /**
     * 单参与者行更新(旧 updateParticipant :560-586):self 额外写 normalized/display;
     * 其余刷新列 = contact_id/lookup_key/姓名/头像/联系地址/发送地址。
     */
    private fun updateParticipant(participant: SyncParticipant, participantId: Long) {
        val values = android.content.ContentValues()
        if (participant.isSelf) {
            // Self participants can refresh their normalized phone numbers(:563-569)
            values.put("normalized_destination", participant.normalizedDestination)
            values.put("display_destination", participant.displayDestination)
        }
        values.put("contact_id", participant.contactId)
        values.put("lookup_key", participant.lookupKey)
        values.put("full_name", participant.fullName)
        values.put("first_name", participant.firstName)
        values.put("profile_photo_uri", participant.profilePhotoUri)
        values.put("contact_destination", participant.contactDestination)
        values.put("send_destination", participant.sendDestination)
        db.update("participants", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, values,
            "_id=?", arrayOf(participantId.toString()))
    }

    /**
     * 默认 self 行 id(旧 getOrCreateSelf(db, DEFAULT_SELF_SUB_ID),BugleDatabaseOperations
     * .java:1556-1570 的等价:查 sub_id = -1;缺则刷新壳后插入)。
     */
    private fun getOrCreateDefaultSelfId(): Long? {
        db.query(
            "SELECT _id FROM participants WHERE sub_id = ?",
            arrayOf(SyncParticipant.DEFAULT_SELF_SUB_ID.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        val shell = refresher.refreshParticipant(SyncParticipant.selfParticipant(
            SyncParticipant.DEFAULT_SELF_SUB_ID))
        return db.insert(
            "participants", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE,
            shell.toContentValues(),
        )
    }

    private fun hasReadContactsPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.READ_CONTACTS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun hasPhonePermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.READ_PHONE_STATE,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private companion object {
        private const val TAG = "ParticipantRefresh"

        /** 订阅色透明(旧 :371 的 Color.TRANSPARENT)。 */
        private const val PARTICIPATION_COLOR_TRANSPARENT = 0

        /**
         * 参与者投影(旧 ParticipantsQuery.PROJECTION,ParticipantData.java:81-98;_id 由
         * 调用处追加在尾部)。
         */
        private val PARTICIPANT_PROJECTION = arrayOf(
            "sub_id", "sim_slot_id", "normalized_destination", "send_destination",
            "display_destination", "full_name", "first_name", "profile_photo_uri",
            "contact_id", "lookup_key", "blocked", "subscription_color",
            "subscription_name", "contact_destination",
        )
    }
}
