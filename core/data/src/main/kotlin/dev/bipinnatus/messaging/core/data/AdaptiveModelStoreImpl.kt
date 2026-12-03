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
package dev.bipinnatus.messaging.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.bipinnatus.messaging.core.domain.AdaptiveModelStore
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [AdaptiveModelStore] 实现(u11):模型状态字节落 `filesDir/adaptive_spam_model.bin`。
 * 失败语义照域契约:load 失败/缺文件 = null(空模型重来);save 失败静默(内存模型
 * 继续工作,只丢跨进程恢复)。
 */
@Singleton
class AdaptiveModelStoreImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : AdaptiveModelStore {

    private val file: File
        get() = File(context.filesDir, MODEL_FILE_NAME)

    override fun load(): ByteArray? = runCatching {
        file.takeIf { it.exists() }?.readBytes()
    }.getOrNull()

    override fun save(bytes: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
    }

    private companion object {
        const val MODEL_FILE_NAME = "adaptive_spam_model.bin"
    }
}
