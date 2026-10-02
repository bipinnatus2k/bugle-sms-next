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

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.messaging.R
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import ezvcard.Ezvcard
import ezvcard.VCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * S3b:VCard 附件详情(ez-vcard 解析;替换 vendor :vendor:vcard 的现代面)。
 * 刻意差异(工单申报):暂无"添加到联系人"按钮(旧 Fragment 的附加动作),
 * 展示面 = 姓名/电话/邮件/组织/备注。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VCardDetailScreen(vCardUri: Uri, onBack: () -> Unit) {
    var fields by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var name by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(vCardUri) {
        withContext(Dispatchers.IO) {
            try {
                val vCard: VCard? = context.contentResolver
                    .openInputStream(vCardUri)?.use { input -> Ezvcard.parse(input).first() }
                if (vCard == null) {
                    failed = true
                } else {
                    val structured = vCard.structuredName
                    name = listOfNotNull(structured?.given, structured?.family)
                        .joinToString(" ")
                        .ifEmpty { vCard.formattedName?.value }
                    val rows = buildList {
                        vCard.telephoneNumbers.forEach { phone ->
                            // ez-vcard 0.12:Telephone 为 URI 属性(tel URI 的 number)。
                            add("电话" to (phone.uri?.number ?: ""))
                        }
                        vCard.emails.forEach { email ->
                            add("邮件" to (email.value ?: ""))
                        }
                        vCard.organizations.forEach { org ->
                            add("组织" to org.values.joinToString(" "))
                        }
                        vCard.notes.forEach { note ->
                            add("备注" to (note.value ?: ""))
                        }
                    }
                    fields = rows.filter { it.second.isNotBlank() }
                }
            } catch (_: Exception) {
                failed = true
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.vcard_detail_activity_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (failed) {
                item {
                    Text(
                        text = "无法解析此联系人卡片",
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                item {
                    Text(
                        text = name ?: "…",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
                items(fields.size) { index ->
                    val (label, value) = fields[index]
                    ListItem(
                        headlineContent = { Text(value) },
                        supportingContent = { Text(label) },
                    )
                }
            }
        }
    }
}

/** [com.android.messaging.ui.VCardDetailActivity] 的 ComposeView 桥(S3b)。 */
fun androidx.compose.ui.platform.ComposeView.bindVCardDetailScreen(
    activity: ComponentActivity,
    vCardUri: Uri,
) {
    setViewCompositionStrategy(
        androidx.compose.ui.platform.ViewCompositionStrategy
            .DisposeOnViewTreeLifecycleDestroyed,
    )
    setContent {
        BugleTheme {
            VCardDetailScreen(vCardUri = vCardUri, onBack = { activity.finish() })
        }
    }
}
