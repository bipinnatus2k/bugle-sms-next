package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

import android.net.Uri

/**
 * 移植兼容 DTO:上游 `MessagePartData` 在本仓的最小等价物。
 *
 * 只保留上游 UI / mapper 实际读取的成员(见 `ConversationMessageUiModelMapper`),
 * 由适配层从本仓 `Message` / `Part` 装配。字段名与上游 getter 对齐,使上游代码
 * 可以按属性语法原样读取。
 */
internal data class MessagePartData(
    val partId: String? = null,
    val text: String? = null,
    val contentUri: Uri? = null,
    val contentType: String? = null,
    val width: Int = 0,
    val height: Int = 0,
)
