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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * S7a P5 License 屏翻转桥(纯文本清单,最简面):内容 = assets/licenses.html 的
 * `<h3>` 标题 + `<pre>` 许可证正文各节,**原样引用该资产**(旧 WebView 的加载源不变),
 * Compose 侧以纯文本渲染(标题 titleMedium + 正文等宽,节间分隔线)。解析函数
 * [parseLicenseSections] 为纯 JVM 函数(可测)。
 */
data class LicenseSection(val title: String, val body: String)

/**
 * licenses.html → 文本节(该资产由本仓维护、结构固定:`<h3>…</h3>` 后跟 `<pre>…</pre>`,
 * 正文无标签嵌套);解析不做 HTML 泛化,只还原固定结构的实体转义。
 */
fun parseLicenseSections(html: String): List<LicenseSection> {
    val sectionRegex = Regex("<h3>\\s*(.*?)\\s*</h3>\\s*<pre>\\s*(.*?)\\s*</pre>", RegexOption.DOT_MATCHES_ALL)
    return sectionRegex.findAll(html).map { match ->
        LicenseSection(unescapeEntities(match.groupValues[1]), unescapeEntities(match.groupValues[2]))
    }.toList()
}

private fun unescapeEntities(text: String): String = text
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&apos;", "'")
    .replace("&#39;", "'")

@Composable
fun LicenseScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    var sections by remember { mutableStateOf<List<LicenseSection>?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(context) {
        sections = withContext(Dispatchers.IO) {
            // 内容字符串原样引用:仍读 assets/licenses.html(旧 LICENSE_URL 同源)。
            val html = context.assets.open("licenses.html").bufferedReader().use { it.readText() }
            parseLicenseSections(html)
        }
    }
    androidx.compose.material3.Scaffold(modifier = modifier) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .testTag("license_list"),
        ) {
            val loaded = sections
            if (loaded == null) {
                // 资产读入前留白(文件 ~30KB,解析即时)。
                item { Text(text = "", modifier = Modifier.padding(16.dp)) }
            } else {
                items(loaded) { section ->
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = section.body,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** [com.android.messaging.ui.LicenseActivity] 的 ComposeView 桥(onCreate 一处调用)。 */
fun ComposeView.bindLicenseScreen(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            LicenseScreen(onBack = { activity.finish() })
        }
    }
}
