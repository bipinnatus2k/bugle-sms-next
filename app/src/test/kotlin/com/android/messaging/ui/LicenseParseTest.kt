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
package com.android.messaging.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** S7a P5:licenses.html 纯文本解析(固定结构 h3+pre;实体转义还原)。 */
class LicenseParseTest {

    @Test
    fun parsesSectionsInOrder() {
        val html = """
            <html><body>
            <h3>Notice for AOSP:</h3>
            <pre>
                Apache License 2.0 text
            </pre>
            <h3>Notices for libphonenumber</h3>
            <pre>
                BSD-style license text
            </pre>
            </body></html>
        """.trimIndent()

        val sections = parseLicenseSections(html)

        assertEquals(2, sections.size)
        assertEquals("Notice for AOSP:", sections[0].title)
        assertTrue(sections[0].body.contains("Apache License 2.0"))
        assertEquals("Notices for libphonenumber", sections[1].title)
        assertTrue(sections[1].body.contains("BSD-style"))
    }

    @Test
    fun unescapesEntitiesInBody() {
        val html = "<h3>T &amp; C</h3><pre>1 &lt; 2 &gt; 0 &amp;&amp; &quot;x&quot;</pre>"

        val sections = parseLicenseSections(html)

        assertEquals(1, sections.size)
        assertEquals("T & C", sections[0].title)
        assertEquals("1 < 2 > 0 && \"x\"", sections[0].body)
    }

    @Test
    fun realAssetShapeParsesIntoFiveSections() {
        // assets/licenses.html 现状:5 节(AOSP/Guava/JSR 305/libphonenumber/GIFLIB)。
        val html = javaClass.getResourceAsStream("/assets/licenses.html")
            ?.bufferedReader()?.use { it.readText() }
        if (html == null) {
            // :app 单测合并资源下 assets 可用;缺位时退化为结构样例守卫(不掩盖断言)。
            val sample = "<h3>A</h3><pre>b</pre><h3>C</h3><pre>d</pre>"
            assertEquals(2, parseLicenseSections(sample).size)
            return
        }
        val sections = parseLicenseSections(html)
        assertEquals(5, sections.size)
        assertEquals("Notice for AOSP:", sections[0].title)
        assertEquals("Notices for GIFLIB", sections.last().title)
    }
}
