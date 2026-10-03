package dev.bipinnatus.messaging.core.data.participant

import android.Manifest
import android.content.Context
import android.database.MatrixCursor
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager

/**
 * 参与者批量刷新的服务面测试(S6/C5;旧 ParticipantRefresh 批量面的行级裁决):
 * Robolectric + 假联系人游标(ShadowContentResolver.setCursor 按 Uri 注册,模式同 :core:data
 * 的 FakeTelephonyProvider / 特征测试的 thread-id 游标)+ ShadowSubscriptionManager。
 * 旧锚 = src/com/android/messaging/datamodel/ParticipantRefresh.java,行号随断言标注。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParticipantRefreshServiceTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var service: ParticipantRefreshService

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        // 库名取极短形:本测试方法名长,Robolectric 的 per-test dataDir + 长方法名在
        // Windows 上逼近 MAX_PATH(260),长库名会越界(SQLITE_CANTOPEN)。
        db = BugleDatabase.create(context, "c5")
        dataStore = MessagingDataStore.create(context)
        service = serviceWith()
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** 服务装配(权限/订阅源按测试需要打开)。 */
    private fun serviceWith(defaultSmsSubId: Int = 1): ParticipantRefreshService {
        val codec = SyncPhoneCodec(
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { defaultSmsSubId },
        )
        val refresher = ParticipantRefresher(
            context = context,
            codec = codec,
            subscriptionInfoForSub = { subId ->
                runCatching {
                    context.getSystemService(SubscriptionManager::class.java)
                        ?.getActiveSubscriptionInfo(subId)
                }.getOrNull()
            },
        )
        return ParticipantRefreshService(
            context = context,
            database = db,
            dataStore = dataStore,
            refresher = refresher,
            gateway = FakeTelephonyGateway(),
            defaultSmsSubscriptionId = { defaultSmsSubId },
            activeSubscriptionInfoList = {
                runCatching {
                    context.getSystemService(SubscriptionManager::class.java)
                        ?.activeSubscriptionInfoList.orEmpty()
                }.getOrNull().orEmpty()
            },
        )
    }


    /**
     * S6 真机回归:默认订阅(-1)的 self 行在订阅信息暂不可得的环境下刷新,既有号码
     * 不得被空串覆盖(修复前:subscriptionInfoForSub(-1) 原样查询恒 null →
     * canonicalForSelf 返回 "" → self 行号码被清空,调试页参与者无号码信息)。
     */
    @Test
    fun selfRefreshKeepsExistingNumberWhenSubscriptionInfoMissing() = kotlinx.coroutines.runBlocking {
        grantPermissions()
        // subId 取非默认值(42):schema 自带 sub_id=-1 默认行,避免断言撞行。
        // 预置 self(-1) 行:号码由(修复前的)旧路径写入,participant_contact_id 未解析。
        val values = android.content.ContentValues().apply {
            put("sub_id", 42)
            put("sim_slot_id", -1)
            put("send_destination", "+8613800138000")
            put("normalized_destination", "+8613800138000")
            put("display_destination", "+86 138 0013 8000")
            put("contact_id", -1L)
            put("blocked", 0)
            put("subscription_color", 0)
        }
        db.openHelper.writableDatabase.insert(
            "participants", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, values)

        service.refreshParticipants(ParticipantRefresher.RefreshMode.SELF_ONLY)

        db.openHelper.writableDatabase
            .query("SELECT normalized_destination, send_destination, display_destination " +
                "FROM participants WHERE sub_id = 42")
            .use { cursor ->
            org.junit.Assert.assertTrue(cursor.moveToFirst())
            org.junit.Assert.assertEquals(
                "+8613800138000",
                cursor.getString(0),
            )
            org.junit.Assert.assertEquals("+8613800138000", cursor.getString(1))
        }
        Unit
    }

    private fun grantPermissions() {
        Shadows.shadowOf(context as android.app.Application).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
        )
    }

    /** 注册假联系人(CP2 替身;[FakeContactsProvider] 按号应答,同款 URI 形态)。 */
    private var contactsProvider: FakeContactsProvider? = null

    private fun registerContact(
        number: String,
        contactId: Long,
        displayName: String?,
        photoUri: String? = null,
        contactNumber: String = number,
        lookupKey: String? = "lk$contactId",
        givenName: String? = "Given-$contactId",
    ) {
        val provider = contactsProvider ?: FakeContactsProvider.register()
            .also { contactsProvider = it }
        provider.put(
            FakeContactsProvider.Contact(
                contactId = contactId,
                displayName = displayName,
                givenName = givenName,
                photoUri = photoUri,
                number = contactNumber,
                lookupKey = lookupKey,
            ),
        )
    }

    private fun execSql(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    private fun queryLong(sql: String): Long? =
        db.openHelper.writableDatabase.query(sql).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    private fun queryString(sql: String): String? =
        db.openHelper.writableDatabase.query(sql).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    /** 预置一名他人参与者 + 可选会话挂载。 */
    private fun seedParticipant(
        id: Long,
        normalized: String,
        contactId: Long = -1,
        fullName: String? = null,
    ) {
        execSql(
            "INSERT INTO participants (_id, sub_id, sim_slot_id, normalized_destination," +
                " send_destination, contact_id, full_name, blocked) VALUES" +
                " ($id, -2, -1, '$normalized', '$normalized', $contactId," +
                " ${fullName?.let { "'$it'" } ?: "NULL"}, 0)",
        )
    }

    private fun seedConversation(id: Long, participantId: Long, currentSelfId: Long? = null) {
        execSql(
            "INSERT INTO conversations (_id, sms_thread_id, sort_timestamp, participant_count," +
                " current_self_id) VALUES ($id, $id, 0, 1," +
                " ${currentSelfId?.toString() ?: "NULL"})",
        )
        execSql(
            "INSERT INTO conversation_participants (conversation_id, participant_id)" +
                " VALUES ($id, $participantId)",
        )
    }

    // ------------------------------------------------------------------
    // 全量:联系人变更 → 姓名/头像/contact_id/联系地址;无匹配 → NOT_FOUND
    // ------------------------------------------------------------------

    @Test
    fun fullRefreshAppliesContactMatchNotFoundAndConversationName() {
        grantPermissions()
        registerContact("+15551230001", contactId = 7, displayName = "Alice")
        seedParticipant(id = 10, normalized = "+15551230001")
        seedParticipant(id = 11, normalized = "+15551230002") // 无联系人
        // 已解析且匹配不变 → 不计入变更(旧 :530-552 逐项比较)。
        registerContact("+15551230003", contactId = 9, displayName = "Carol")
        seedParticipant(id = 12, normalized = "+15551230003", contactId = 9, fullName = "Carol")
        seedConversation(id = 50, participantId = 10)
        execSql("INSERT INTO participants ( _id, sub_id ) VALUES ( 99, -1 )") // 默认 self

        val changed = service.refreshParticipants(ParticipantRefresher.RefreshMode.FULL)

        // 变更计数:10(新匹配)+ 11(NOT_FOUND)+ 12(contact_destination 落列,旧 :536-551
        // 的五项比较:现值为 NULL、匹配值非空 → 有变)+ 99(self 号码腿置空串,旧 :387-400)。
        assertEquals(4, changed)
        // 匹配行:姓名/first/lookup/联系地址落列(旧 :541-551)。
        assertEquals("Alice", queryString("SELECT full_name FROM participants WHERE _id = 10"))
        assertEquals("Given-7", queryString("SELECT first_name FROM participants WHERE _id = 10"))
        assertEquals(7L, queryLong("SELECT contact_id FROM participants WHERE _id = 10"))
        assertEquals("lk7", queryString("SELECT lookup_key FROM participants WHERE _id = 10"))
        // 无匹配行:CONTACT_ID_NOT_FOUND = -2 + 姓名清空(旧 :481-491)。
        assertEquals(-2L, queryLong("SELECT contact_id FROM participants WHERE _id = 11"))
        assertNull(queryString("SELECT full_name FROM participants WHERE _id = 11"))
        // 已解析行:contact_destination 补列(旧 :536/:546),姓名/ID 不变。
        assertEquals("Carol", queryString("SELECT full_name FROM participants WHERE _id = 12"))
        assertEquals(9L, queryLong("SELECT contact_id FROM participants WHERE _id = 12"))
        assertEquals(
            "+15551230003",
            queryString("SELECT contact_destination FROM participants WHERE _id = 12"),
        )
        // 会话名按刷新后参与者重算(旧 refreshConversationsForParticipants :1684-1695)。
        assertEquals("Alice", queryString("SELECT name FROM conversations WHERE _id = 50"))
    }

    // ------------------------------------------------------------------
    // 增量:仅未解析(contact_id = -1)参与者刷新(旧 :231-235)
    // ------------------------------------------------------------------

    @Test
    fun incrementalRefreshOnlyTouchesUnresolvedParticipants() {
        grantPermissions()
        registerContact("+15551230001", contactId = 7, displayName = "Alice")
        registerContact("+15551230003", contactId = 9, displayName = "Carol")
        seedParticipant(id = 10, normalized = "+15551230001")
        seedParticipant(id = 12, normalized = "+15551230003", contactId = 9, fullName = "Carol")

        val changed =
            service.refreshParticipants(ParticipantRefresher.RefreshMode.INCREMENTAL)

        // 两行都未解析(contact_id = -1):10 新匹配;12 的 contact_destination 补列。
        assertEquals(2, changed)
        assertEquals("Alice", queryString("SELECT full_name FROM participants WHERE _id = 10"))
        assertEquals("Carol", queryString("SELECT full_name FROM participants WHERE _id = 12"))
    }

    // ------------------------------------------------------------------
    // self 名册:新订阅建行 / 槽位色名回写 / 非活跃复位 / 会话 self id 回退(旧 :330-381/:675-694)
    // ------------------------------------------------------------------

    @Test
    fun selfListRefreshCreatesRowsWritesSubscriptionInfoAndRevertsStaleConversationSelfIds() {
        grantPermissions()
        val shadowSm = Shadows.shadowOf(context.getSystemService(SubscriptionManager::class.java))
        shadowSm.setActiveSubscriptionInfoList(arrayListOf(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                .setId(1).setSimSlotIndex(0).setIccId("icc1").setCountryIso("us")
                .setNumber("+15550000001").setDisplayName("SIM1").setIconTint(111)
                .buildSubscriptionInfo(),
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                .setId(2).setSimSlotIndex(1).setIccId("icc2").setCountryIso("us")
                .setNumber("+15550000002").setDisplayName("SIM2").setIconTint(222)
                .buildSubscriptionInfo(),
        ))
        // 既有:默认 self(Room onCreate 的 bootstrap 种子行)+ 一张已拔卡的旧 SIM
        // (挂在一个会话上)。
        execSql(
            "INSERT INTO participants (_id, sub_id, sim_slot_id, subscription_color," +
                " subscription_name) VALUES ( 98, 3, 2, 9, 'OLD')",
        )
        seedConversation(id = 60, participantId = 98, currentSelfId = 98)

        service.refreshSelfParticipantList()

        // 新订阅建行(旧 :344-350,CREATE_SELF_PARTICIPANT_SQL 形态)。
        val sub1 = queryLong("SELECT _id FROM participants WHERE sub_id = 1")
        val sub2 = queryLong("SELECT _id FROM participants WHERE sub_id = 2")
        assertTrue(sub1 != null && sub2 != null)
        // 槽位/色/名回写(旧 :361-369);默认订阅额外映射到默认 self(旧 :353-357)。
        assertEquals(0L, queryLong("SELECT sim_slot_id FROM participants WHERE sub_id = 1"))
        assertEquals("SIM1", queryString("SELECT subscription_name FROM participants WHERE sub_id = 1"))
        assertEquals(1L, queryLong("SELECT sim_slot_id FROM participants WHERE sub_id = 2"))
        assertEquals("SIM2", queryString("SELECT subscription_name FROM participants WHERE sub_id = 2"))
        assertEquals("SIM1", queryString("SELECT subscription_name FROM participants WHERE sub_id = -1"))
        assertEquals(111L, queryLong("SELECT subscription_color FROM participants WHERE sub_id = -1"))
        // 非活跃 self 复位(旧 :370-373)。
        assertEquals(-1L, queryLong("SELECT sim_slot_id FROM participants WHERE sub_id = 3"))
        assertEquals(0L, queryLong("SELECT subscription_color FROM participants WHERE sub_id = 3"))
        assertEquals("", queryString("SELECT subscription_name FROM participants WHERE sub_id = 3"))
        // 持非活跃 self 的会话回退默认 self(旧 refreshConversationSelfIds :675-694;
        // 默认 self = bootstrap 种子行)。
        val defaultSelfId = queryLong("SELECT _id FROM participants WHERE sub_id = -1")!!
        assertEquals(
            defaultSelfId,
            queryLong("SELECT current_self_id FROM conversations WHERE _id = 60"),
        )
    }

    // ------------------------------------------------------------------
    // 变更标记:FULL 开场复位(旧 resetNeedFullRefresh :216-220 / getNeedFullRefresh :158-175)
    // ------------------------------------------------------------------

    @Test
    fun fullRefreshResetsTheDataStoreChangeFlag() {
        grantPermissions()
        kotlinx.coroutines.runBlocking { service.setParticipantRefreshNeeded(true) }
        assertTrue(
            kotlinx.coroutines.runBlocking { service.isParticipantRefreshNeeded() },
        )
        service.refreshParticipants(ParticipantRefresher.RefreshMode.FULL)
        assertFalse(
            kotlinx.coroutines.runBlocking { service.isParticipantRefreshNeeded() },
        )
    }

    // ------------------------------------------------------------------
    // 权限门:无联系人/电话权限 → 整体跳过(旧 :211-214)
    // ------------------------------------------------------------------

    @Test
    fun missingPermissionsSkipTheRefreshEntirely() {
        // Robolectric 缺省不授权;不注册联系人游标,seed 行不应被改。
        seedParticipant(id = 10, normalized = "+15551230001")
        val changed = service.refreshParticipants(ParticipantRefresher.RefreshMode.FULL)
        assertEquals(0, changed)
        assertNull(queryString("SELECT full_name FROM participants WHERE _id = 10"))
        assertNull(queryLong("SELECT _id FROM participants WHERE sub_id = 1"))
    }
}
