package dev.bipinnatus.messaging.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.IncomingSms
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.SentSmsInsert
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/**
 * TelephonySmsGatewayImpl 的 ShadowContentResolver 记录断言(phase-2 X3)。
 *
 * 每个测试锁一个旧操作点的 ContentValues 组装/选择子/返回值契约(锚点见 domain 接口
 * KDoc 与实现注释);不真连 telephony provider,断言落在 shadow 记录的语句上。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelephonySmsGatewayImplTest {

    private lateinit var gateway: TelephonySmsGatewayImpl
    private lateinit var shadowResolver: ShadowContentResolver

    @Before
    fun setUp() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        shadowResolver = shadowOf(resolver)
        gateway = TelephonySmsGatewayImpl(RuntimeEnvironment.getApplication())
    }

    // ------------------------------------------------------------------
    // insertInbox(ReceiveSmsMessageAction.java:117 组包面)
    // ------------------------------------------------------------------

    @Test
    fun insertInbox_recordsFullLegacyColumnSetOnInboxUri() = runBlocking {
        val returned = gateway.insertInbox(
            IncomingSms(
                subId = 2,
                address = "555-0100",
                body = "hi there",
                dateMillis = 1_000L,
                dateSentMillis = 900L,
                read = false,
                seen = true,
                protocol = 0,
                subject = "subj",
                replyPathPresent = true,
                serviceCenter = "+15550199",
                errorCode = 0,
            ),
        )

        // shadow 默认也为每次 insert 造一个非空 Uri(gateway 契约:非 null = 成功)。
        assertTrue(!returned.isNullOrBlank())
        val statement = shadowResolver.insertStatements.single()
        assertEquals(Sms.Inbox.CONTENT_URI, statement.uri)
        val values = statement.contentValues
        assertEquals("555-0100", values.getAsString(Sms.ADDRESS))
        assertEquals("hi there", values.getAsString(Sms.BODY))
        assertEquals(1_000L, values.getAsLong(Sms.DATE))
        assertEquals(900L, values.getAsLong(Sms.DATE_SENT))
        // read=0 / seen=1:入向在 telephony 侧恒 seen(ReceiveSmsMessageAction.java:113-114)。
        assertEquals(0, values.getAsInteger(Sms.READ))
        assertEquals(1, values.getAsInteger(Sms.SEEN))
        assertEquals(2, values.getAsInteger(Sms.SUBSCRIPTION_ID))
        assertEquals(0, values.getAsInteger(Sms.PROTOCOL))
        assertEquals("subj", values.getAsString(Sms.SUBJECT))
        assertEquals(1, values.getAsInteger(Sms.REPLY_PATH_PRESENT))
        assertEquals("+15550199", values.getAsString(Sms.SERVICE_CENTER))
        assertEquals(0, values.getAsInteger(Sms.ERROR_CODE))
        // 收件路径从不写 THREAD_ID(交 provider 解析)。
        assertNull(values.get(Sms.THREAD_ID))
    }

    // ------------------------------------------------------------------
    // insertSentMessage(addMessageToUri 列组,MmsUtils.java:827-852)
    // ------------------------------------------------------------------

    @Test
    fun insertSentMessage_statusNoneOmitsStatusColumn() = runBlocking {
        val returned = gateway.insertSentMessage(
            SentSmsInsert(
                subId = 1,
                destination = "555-0101",
                text = "outgoing",
                dateMillis = 2_000L,
                threadId = null,
                telephonyStatus = -1, // STATUS_NONE
            ),
        )

        assertTrue(!returned.isNullOrBlank())
        val statement = shadowResolver.insertStatements.single()
        // 旧码插基础表 + TYPE 列,不用 Sms.Sent URI(InsertNewMessageAction.java:308-314)。
        assertEquals(Sms.CONTENT_URI, statement.uri)
        val values = statement.contentValues
        assertEquals("555-0101", values.getAsString(Sms.ADDRESS))
        assertEquals("outgoing", values.getAsString(Sms.BODY))
        assertEquals(2_000L, values.getAsLong(Sms.DATE))
        // 发送路径 read=seen=1(MmsUtils.java:837-838)。
        assertEquals(1, values.getAsInteger(Sms.READ))
        assertEquals(1, values.getAsInteger(Sms.SEEN))
        assertEquals(1, values.getAsInteger(Sms.SUBSCRIPTION_ID))
        assertEquals(2, values.getAsInteger(Sms.TYPE))
        // STATUS_NONE → 不写 STATUS(addMessageToUri,MmsUtils.java:842-844)。
        assertNull(values.get(Sms.STATUS))
        // threadId null → 不写 THREAD_ID(MmsUtils.java:848-850)。
        assertNull(values.get(Sms.THREAD_ID))
    }

    @Test
    fun insertSentMessage_explicitStatusAndThreadIdAreWritten() = runBlocking {
        gateway.insertSentMessage(
            SentSmsInsert(
                subId = 1,
                destination = "555-0101",
                text = "broadcast",
                dateMillis = 3_000L,
                threadId = 7L,
                telephonyStatus = 0, // STATUS_COMPLETE(广播路径,InsertNewMessageAction.java:313)
            ),
        )

        val values = shadowResolver.insertStatements.single().contentValues
        assertEquals(0, values.getAsInteger(Sms.STATUS))
        assertEquals(7L, values.getAsLong(Sms.THREAD_ID))
    }

    // ------------------------------------------------------------------
    // updateSmsSendingStatus(SendMessageAction.java:330-363 映射)
    // ------------------------------------------------------------------

    @Test
    fun updateSendingStatus_mapsFailureStateToTypeFailed() = runBlocking {
        // shadow 未接管时 update 默认返 1 = "影响一行" → 契约判 true(MmsUtils.java:884-887;
        // 0 行的 false 分支由 updateSendingStatus_reportsFalseWhenProviderAffectsNoRow 锁定)。
        val success = gateway.updateSmsSendingStatus(
            "content://sms/11",
            MessageState.OUTGOING_FAILED,
            dateSentMillis = 4_000L,
        )

        val statement = shadowResolver.updateStatements.single()
        assertEquals(Uri.parse("content://sms/11"), statement.uri)
        assertEquals(5 /* MESSAGE_TYPE_FAILED */, statement.contentValues.getAsInteger(Sms.TYPE))
        assertEquals(4_000L, statement.contentValues.getAsLong(Sms.DATE))
        assertTrue(success)
    }

    @Test
    fun updateSendingStatus_mapsInFlightStatesToTypeSent() = runBlocking {
        gateway.updateSmsSendingStatus("content://sms/12", MessageState.OUTGOING_SENDING, 5_000L)
        gateway.updateSmsSendingStatus("content://sms/13", MessageState.OUTGOING_DELIVERED, 6_000L)

        assertEquals(2, shadowResolver.updateStatements.size)
        assertEquals(2 /* MESSAGE_TYPE_SENT */, shadowResolver.updateStatements[0].contentValues.getAsInteger(Sms.TYPE))
        assertEquals(2 /* MESSAGE_TYPE_SENT */, shadowResolver.updateStatements[1].contentValues.getAsInteger(Sms.TYPE))
    }

    @Test
    fun updateSendingStatus_nonOutgoingStatesSkipUpdateAndReportSuccess() = runBlocking {
        val success = gateway.updateSmsSendingStatus(
            "content://sms/14",
            MessageState.OUTGOING_DRAFT, // 旧 default 分支 → MESSAGE_TYPE_ALL → 跳过
            7_000L,
        )

        assertTrue(success)
        assertTrue(shadowResolver.updateStatements.isEmpty())
    }

    @Test
    fun updateSendingStatus_reportsTrueWhenProviderAffectsOneRow() = runBlocking {
        // 注册一个 update 恒返 1 的 stub provider(ContentProviderController 注册进 shadow),
        // 锁"影响行数 == 1 → true"的成功路径。
        ContentProviderControllerStub.register(updateResult = 1)

        val success = gateway.updateSmsSendingStatus(
            "content://sms/15",
            MessageState.OUTGOING_RESENDING,
            8_000L,
        )

        assertTrue(success)
    }

    @Test
    fun updateSendingStatus_reportsFalseWhenProviderAffectsNoRow() = runBlocking {
        // 行数 0(地址已被删等)→ false,旧码以 false 判 telephony 更新失败并标消息失败
        // (SendMessageAction.java:363-366)。
        ContentProviderControllerStub.register(updateResult = 0)

        val success = gateway.updateSmsSendingStatus(
            "content://sms/16",
            MessageState.OUTGOING_COMPLETE,
            9_000L,
        )

        assertFalse(success)
    }

    // ------------------------------------------------------------------
    // updateSmsDeliveryStatus(MmsUtils.java:1122-1136)
    // ------------------------------------------------------------------

    @Test
    fun updateDeliveryStatus_writesStatusAndDateSent() = runBlocking {
        gateway.updateSmsDeliveryStatus("content://sms/21", telephonyStatus = 0, dateSentMillis = 9_000L)

        val statement = shadowResolver.updateStatements.single()
        assertEquals(Uri.parse("content://sms/21"), statement.uri)
        assertEquals(0, statement.contentValues.getAsInteger(Sms.STATUS))
        assertEquals(9_000L, statement.contentValues.getAsLong(Sms.DATE_SENT))
        assertNull(statement.where)
    }

    @Test
    fun updateDeliveryStatus_nullUriIsNoOp() = runBlocking {
        gateway.updateSmsDeliveryStatus(null, telephonyStatus = 0, dateSentMillis = 9_000L)

        assertTrue(shadowResolver.updateStatements.isEmpty())
    }

    // ------------------------------------------------------------------
    // markThreadRead(MmsUtils.updateSmsReadStatus,MmsUtils.java:1304-1327 / :350-377:
    // S12 起双表——sms 毫秒 + mms 秒,见接口 KDoc)
    // ------------------------------------------------------------------

    @Test
    fun markThreadRead_updatesThreadScopedReadAndSeen() = runBlocking {
        val count = gateway.markThreadRead(threadId = 4L, beforeTimestampMillis = 1_000L)

        // SMS 腿。
        val smsStatement = shadowResolver.updateStatements.single {
            Sms.CONTENT_URI == it.uri
        }
        // 选择子逐字对照旧 String.format 拼接(MmsUtils.java:1312-1320)。
        assertEquals("thread_id=4 AND date<=1000 AND read=0", smsStatement.where)
        assertNull(smsStatement.selectionArgs)
        assertEquals(1, smsStatement.contentValues.getAsInteger("read"))
        assertEquals(1, smsStatement.contentValues.getAsInteger("seen"))
        // MMS 同型腿(旧 :1322-1327;date 列为秒,入参毫秒/1000)。
        val mmsStatement = shadowResolver.updateStatements.single {
            Mms.CONTENT_URI == it.uri
        }
        assertEquals("thread_id=4 AND date<=1 AND read=0", mmsStatement.where)
        assertEquals(1, mmsStatement.contentValues.getAsInteger("read"))
        assertEquals(1, mmsStatement.contentValues.getAsInteger("seen"))
        // shadow 未接管时 update 返 1(行数透传给调用方;返回值 = SMS 侧行数,接口 KDoc)。
        assertEquals(1, count)
    }
}

/**
 * 测试用 stub provider:update 返回可配置行数(模拟 telephony 侧的更新结果)。
 * 用 ContentProviderController 注册(权威 "sms"),shadow 的 update 委托给 provider。
 */
private class StubSmsProvider(private val updateResult: Int) : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = updateResult
}

private object ContentProviderControllerStub {

    fun register(updateResult: Int) {
        org.robolectric.android.controller.ContentProviderController
            .of(StubSmsProvider(updateResult))
            .create("sms")
    }
}
