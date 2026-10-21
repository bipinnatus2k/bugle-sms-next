package com.android.messaging.di.settings

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.SettingsRepository

/**
 * S1/U5 设置三屏翻转桥(ConversationAccess 同款接缝纪律):legacy 设置 Activity 通过
 * EntryPoint 取 [SettingsRepository],组装 VM,把 Compose 屏装进 ComposeView。
 * VM 在组合外构造一次(K2 IR 嵌套 lambda 限制,见 ConversationAccess KDoc)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SettingsAccessEntryPoint {


    fun settingsRepository(): SettingsRepository
}