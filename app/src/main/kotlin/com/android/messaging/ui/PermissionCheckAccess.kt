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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.android.messaging.R
import dev.bipinnatus.messaging.core.designsystem.BugleTheme

/**
 * S7a P1 权限守卫屏翻转桥(照 VCardDetail/ClassZero 的 :app 小屏先例——屏小、无仓库
 * 依赖,不设 feature 模块):守卫重定向逻辑(redirectIfNeeded/tryRequestPermission/
 * 自动拒绝判定)**原样留在 [com.android.messaging.ui.PermissionCheckActivity]**,本桥只
 * 承接展示面(照搬 res/layout/permission_check_activity 的信息结构:宣传语/"操作步骤"
 * 提示/守卫插图/退出-继续-去设置三按钮)。
 *
 * "自动拒绝"态(系统因"永不再问"秒拒,旧 onRequestPermissionsResult 的 250ms 判定)由
 * 宿主经 [newAutoDeniedState] 创建的标志位驱动:继续按钮隐藏、去设置按钮与操作步骤
 * 提示显示(旧 View GONE/INVISIBLE/VISIBLE 语义)。
 */

/** Java 侧构造状态 helper(Java 不能静态直引 Kotlin 顶层函数,S3b 教训)。 */
fun newAutoDeniedState(): MutableState<Boolean> =
    androidx.compose.runtime.mutableStateOf(false)

/** [com.android.messaging.ui.PermissionCheckActivity] 的 ComposeView 桥(onCreate 一处调用)。 */
fun ComposeView.bindPermissionCheckScreen(
    activity: ComponentActivity,
    autoDenied: MutableState<Boolean>,
) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {

































































































        BugleTheme {
            PermissionCheckScreen(
                autoDenied = autoDenied.value,
                onExit = { activity.finish() },
                onNext = {
                    (activity as com.android.messaging.ui.PermissionCheckActivity)
                        .tryRequestPermission()
                },
                onOpenSettings = {
                    // 旧按钮逻辑原样(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    // PermissionCheckActivity.java:65-69)。
                    activity.startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + activity.packageName),
                        )
                    )
                },
            )
        }
    }
}

@Composable
fun PermissionCheckScreen(
    autoDenied: Boolean,
    onExit: () -> Unit,
    onNext: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = colorResource(R.color.permission_check_activity_background)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(background),
    ) {
        Text(
            text = stringResource(R.string.required_permissions_promo),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 96.dp, start = 32.dp, end = 32.dp),
        )
        // 旧 android:visibility="invisible"(占位不绘制);自动拒绝后转 VISIBLE。
        Text(
            text = stringResource(R.string.enable_permission_procedure),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, start = 32.dp, end = 32.dp)
                .alpha(if (autoDenied) 1f else 0f),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 40.dp),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(R.drawable.permissions),
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
        }
        HorizontalDivider(color = Color.White, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            PromoButton(
                text = stringResource(R.string.exit),
                onClick = onExit,
                modifier = Modifier.weight(1f),
            )
            if (!autoDenied) {
                // 旧 id/next:自动拒绝态 GONE。
                PromoButton(
                    text = stringResource(R.string.next_with_arrow),
                    onClick = onNext,
                    modifier = Modifier.weight(1f),
                )
            } else {
                // 旧 id/settings:自动拒绝态 VISIBLE(引导去系统应用设置页)。
                PromoButton(
                    text = stringResource(R.string.settings_with_arrow),
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PromoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(Color.White)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

