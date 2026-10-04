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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.messaging.R
import dev.bipinnatus.messaging.core.designsystem.BugleTheme

/**
 * S3b:Class 0 消息的 Compose 对话面(取代旧 AlertDialog;队列/计时/保存逻辑在
 * [com.android.messaging.ui.ClassZeroActivity] 里原样保留)。消息为 null = 无可展示,
 * 宿主已自行推进队列。
 *
 * S7b L3a:宿主 Kotlin 化后 [newClassZeroDialogMessageState](Java 侧 mutableStateOf
 * 不可静态直引的桥)失去唯一读者随删;dialogMessage 参数回归真实类型 MutableState<String?>
 * (旧 Java 消费期的擦除伪装撤销;组合侧 null 守卫本就按可空处理)。
 */
fun androidx.compose.ui.platform.ComposeView.bindClassZeroScreen(
    activity: ComponentActivity,
    dialogMessage: MutableState<String?>,
    onSave: Runnable,
    onCancel: Runnable,
) {
    setViewCompositionStrategy(
        androidx.compose.ui.platform.ViewCompositionStrategy
            .DisposeOnViewTreeLifecycleDestroyed,
    )
    setContent {
        BugleTheme {
            val message by dialogMessage
            if (message != null) {
                AlertDialog(
                    onDismissRequest = { /* 旧 setCancelable(false):不可点外关闭 */ },
                    title = { Text(stringResource(R.string.class_0_message_activity)) },
                    text = { Text(message.orEmpty()) },
                    confirmButton = {
                        TextButton(onClick = { onSave.run() }) {
                            Text(stringResource(R.string.save))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { onCancel.run() }) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    },
                )
            } else {
                Surface(modifier = Modifier.fillMaxWidth()) {}
            }
        }
    }
}
