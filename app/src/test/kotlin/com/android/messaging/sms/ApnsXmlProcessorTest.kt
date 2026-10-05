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
package com.android.messaging.sms

import android.util.Xml
import com.android.messaging.CharacterizationTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader

/**
 * S7b 设备崩溃回归(真机 FATAL:getAttributeValue must not be null,启动链
 * BugleApplication.initializeAsync → MmsConfig.load → ApnsXmlProcessor.processMmsConfig):
 * 锁定 Java 原版的空值容忍语义——mms_config.xml 根标签无 mcc/mnc 属性时
 * canonicalizeMccMnc(null,null) 走 parseInt(null) NFE 捕获 + 字符串拼接的
 * "nullnull" 垃圾串路径;L3.4 Kotlin 化曾误标非空参数使该路径变 NPE。
 *
 * @Config 注记(S1/PermissionCheckScreenSmokeTest 同款):application =
 * CharacterizationTestApplication——真 BugleApplication.onCreate 会注册 Factory
 * 单例静态(同 sandbox 第二条用例即炸)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class ApnsXmlProcessorTest {
    private class RecordingHandler : ApnsXmlProcessor.MmsConfigHandler {
        val entries = ArrayList<Array<String?>>()

        override fun process(mccMnc: String?, key: String?, value: String?, type: String?) {
            entries.add(arrayOf(mccMnc, key, value, type))
        }
    }

    private fun parse(xml: String): RecordingHandler {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val handler = RecordingHandler()
        ApnsXmlProcessor.get(parser).setMmsConfigHandler(handler).process()
        return handler
    }

    @Test
    fun rootTagWithoutMccMncAttributesParityJunkString() {
        // stock mms_config.xml 根标签形态:<mms_config version="4">(无 mcc/mnc)。
        // Java 同位:canonicalizeMccMnc(null,null) = "nullnull",handler 照常收键值。
        val handler = parse(
            "<mms_config version=\"4\">" +
                "<int name=\"enabled\">1</int>" +
                "<string name=\"user_agent\">Android-Messaging/1.0</string>" +
                "</mms_config>",
        )
        assertEquals(2, handler.entries.size)
        assertEquals("nullnull", handler.entries[0][0])
        assertEquals("enabled", handler.entries[0][1])
        assertEquals("1", handler.entries[0][2])
        assertEquals("int", handler.entries[0][3])
        assertEquals("Android-Messaging/1.0", handler.entries[1][2])
        assertEquals("string", handler.entries[1][3])
    }

    @Test
    fun mccMncAttributesAreCanonicalized() {
        val handler = parse(
            "<mms_config mcc=\"310\" mnc=\"260\">" +
                "<bool name=\"enabled\">true</bool>" +
                "</mms_config>",
        )
        assertEquals(1, handler.entries.size)
        assertEquals("310260", handler.entries[0][0])
        assertEquals("true", handler.entries[0][2])
        assertEquals("bool", handler.entries[0][3])
    }

    @Test
    fun missingNameAttributeToleratedAsNull() {
        // <int> 无 name 属性 → key=null,Java 期即静默传给 handler
        // (update 的 Bundle put 容忍 null 键),不得崩。
        val handler = parse("<mms_config><int>7</int></mms_config>")
        assertEquals(1, handler.entries.size)
        assertNull(handler.entries[0][1])
        assertEquals("7", handler.entries[0][2])
    }
}
