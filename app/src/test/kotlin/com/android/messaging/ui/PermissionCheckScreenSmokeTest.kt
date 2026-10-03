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

import android.content.ComponentName
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * 冒烟:权限守卫屏在 Robolectric + Compose 下可渲染(S7a P1):初始态 = 宣传语 +
 * 退出/继续(旧 permission_check_activity 布局);"系统自动拒绝"态翻转 = 继续隐藏、
 * 去设置出现(旧 onRequestPermissionsResult 的 250ms 判定后的 View GONE/VISIBLE 语义)。
 *
 * @Config 注记(S1/LegacySettingsRepositoryPrefsTest 同款):application =
 * CharacterizationTestApplication——真 BugleApplication.onCreate 会注册 Factory 单例
 * 静态(同 sandbox 第二条用例即炸,S1 已踩过的坑)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class)
class PermissionCheckScreenSmokeTest {

    /**
     * :app(application 模块)的本地测试 APK 按 AGP 现行为打包**生产** merged manifest
     * ——testImplementation 的 ui-test-manifest 空宿主与 test sourceSet manifest 都不并入
     *(:feature 库模块的 unitTest manifest 会并入,故库内冒烟不受影响)。createComposeRule
     * 的空 Activity 宿主因此解析不到(Unable to resolve activity);在 compose 规则之前
     * 运行时补登记到 Robolectric PackageManager(RuleChain 保证先于 createComposeRule)。
     */
    private val registerComposeHostActivity = TestRule { base, _ ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        Shadows.shadowOf(context.packageManager).addActivityIfNotPresent(
            ComponentName(context.packageName, "androidx.activity.ComponentActivity"),
        )
        base
    }

    private val composeTestRule = createComposeRule()

    @get:Rule
    val composeRule: TestRule = RuleChain
        .outerRule(registerComposeHostActivity)
        .around(composeTestRule)

    @Test
    fun initialStateShowsExitAndNext() {
        val clicks = mutableListOf<String>()
        composeTestRule.setContent {
            PermissionCheckScreen(
                autoDenied = false,
                onExit = { clicks += "exit" },
                onNext = { clicks += "next" },
                onOpenSettings = { clicks += "settings" },
            )
        }

        composeTestRule.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication()
                .getString(com.android.messaging.R.string.exit),
        ).performClick()
        composeTestRule.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication()
                .getString(com.android.messaging.R.string.next_with_arrow),
        ).performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("exit", "next"), clicks)
    }

    @Test
    fun autoDeniedStateSwapsNextForSettings() {
        composeTestRule.setContent {
            PermissionCheckScreen(
                autoDenied = true,
                onExit = {},
                onNext = {},
                onOpenSettings = {},
            )
        }

        // 继续按钮消失、操作步骤提示可见、去设置按钮出现。
        composeTestRule.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication()
                .getString(com.android.messaging.R.string.next_with_arrow),
        ).assertDoesNotExist()
        composeTestRule.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication()
                .getString(com.android.messaging.R.string.enable_permission_procedure),
        ).assertExists()
        composeTestRule.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication()
                .getString(com.android.messaging.R.string.settings_with_arrow),
        ).assertExists()
    }
}
