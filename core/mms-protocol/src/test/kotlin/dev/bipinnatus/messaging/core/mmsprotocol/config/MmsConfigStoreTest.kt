package dev.bipinnatus.messaging.core.mmsprotocol.config

import android.content.Context
import android.os.Bundle
import dev.bipinnatus.messaging.core.mmsprotocol.config.ApnsXmlProcessor.Companion.canonicalizeMccMnc
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore.Companion.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser

/**
 * Z1:MmsConfigStore 的资源解析 + 键登记 + 失效语义测试(测试夹具
 * src/test/res/xml/mms_config.xml 刻意异于主工程资源,断言确实装载了本资源)。
 * 系统覆盖叠加(SmsManager.getCarrierConfigValues)在 Robolectric 下为 no-op
 * (无 isms 服务 → null → 不覆盖,与旧 loadFromSystem 的 try/catch 空值语义一致),
 * 该叠加顺序由 loadLocked 的调用序锚定,真机面在 Z2 对照。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsConfigStoreTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun store(): MmsConfigStore = MmsConfigStore(context, fallbackUserAgent = { "BugleFallback/9" })

    @Test
    fun resourceParsingLoadsFixtureValues() {
        val s = store()
        assertEquals(123456, s.maxMessageSize(-1)) // 夹具值(非主工程的 307200)
        assertEquals(320, s.maxImageWidth(-1))
        assertEquals(240, s.maxImageHeight(-1))
        assertTrue(s.transIdEnabled(-1)) // 夹具 enabledTransID=true(默认 false)
        assertTrue(s.notifyWapMmsc(-1)) // 夹具 true(默认 false)
        assertFalse(s.supportMmsContentDisposition(-1)) // 夹具 false(默认 true)
        assertEquals(45000, s.httpSocketTimeout(-1)) // 夹具(默认 60000)
        assertEquals("x-magic:static-value|x-empty:##NAI##", s.httpParams(-1))
    }

    @Test
    fun typedUpdateWritesBundleAndDropsBadNumbers() {
        val values = Bundle()
        update(values, MmsConfigKeys.KEY_TYPE_INT, "maxMessageSize", "999")
        update(values, MmsConfigKeys.KEY_TYPE_BOOL, "enabledMMS", "false")
        update(values, MmsConfigKeys.KEY_TYPE_STRING, "httpParams", "a:b")
        assertEquals(999, values.getInt("maxMessageSize"))
        assertFalse(values.getBoolean("enabledMMS"))
        assertEquals("a:b", values.getString("httpParams"))
        // 非法数字按旧 update 记日志丢弃(BugleCarrierConfigValuesLoader.java:177-180)。
        update(values, MmsConfigKeys.KEY_TYPE_INT, "bad", "12x")
        assertFalse(values.containsKey("bad"))
        // null 键安全丢弃。
        update(values, MmsConfigKeys.KEY_TYPE_INT, null, "1")
    }

    @Test
    fun invalidateReloadsFromResources() {
        val s = store()
        assertEquals(123456, s.maxMessageSize(-1))
        s.invalidate()
        // 失效后重载仍取到资源值(缓存被清后重查)。
        assertEquals(123456, s.maxMessageSize(-1))
    }

    @Test
    fun effectiveSubIdNormalizesNegativeToDefault() {
        val s = store()
        assertEquals(-1, s.effectiveSubId(-1)) // Robolectric 无默认订阅 → 保持 -1
        assertEquals(5, s.effectiveSubId(5))
        assertEquals(-1, s.effectiveSubId(-7))
    }

    @Test
    fun userAgentFallsBackWhenTelephonyUnset() {
        val s = store()
        // Robolectric 无 telephony 服务 → 回退注入值(旧 "Bugle/<version>" 通道的接缝)。
        assertEquals("BugleFallback/9", s.userAgent())
        assertEquals(MmsConfigStore.MMS_UA_PROFILE_URL_DEFAULT, s.uaProfUrl())
    }

    @Test
    fun canonicalizeMccMncPadsAndKeepsInvalidAsIs() {
        assertEquals("460001", canonicalizeMccMnc("460", "1")) // "%03d%03d"
        assertEquals("310004", canonicalizeMccMnc("310", "004"))
        assertEquals("abc123", canonicalizeMccMnc("abc", "123")) // 非法原样拼接
        assertEquals("", canonicalizeMccMnc(null, null))
    }

    @Test
    fun apnsXmlProcessorParsesMmsConfigKeysAndTypes() {
        val xml =
            "<mms_config version=\"4\">" +
                "<bool name=\"enabledMMS\">true</bool>" +
                "<int name=\"maxMessageSize\">307200</int>" +
                "<string name=\"httpParams\">h:v1|h:v2</string>" +
            "</mms_config>"
        val parser: XmlPullParser = org.xmlpull.v1.XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(xml))
        val values = Bundle()
        ApnsXmlProcessor.get(parser)
            .setMmsConfigHandler { mccMnc, key, value, type ->
                assertEquals("", mccMnc) // 无 mcc/mnc 属性 → parse(null) NFE → 原样拼接为空
                MmsConfigStore.update(values, type, key, value)
            }
            .process()
        assertTrue(values.getBoolean("enabledMMS"))
        assertEquals(307200, values.getInt("maxMessageSize"))
        assertEquals("h:v1|h:v2", values.getString("httpParams"))
        assertNull(values.getString("nonexistent"))
    }
}
