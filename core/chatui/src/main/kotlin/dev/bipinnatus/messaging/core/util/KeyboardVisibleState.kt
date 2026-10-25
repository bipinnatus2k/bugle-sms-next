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

package dev.bipinnatus.messaging.core.util

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * 视窗底部被软键盘遮住的比例阈值:可见帧以下的空间超过屏幕高的这个份额,即判定键盘
 * 可见。provenance: stream-measured(数值属事实,ADR-0005 2026-10-25 修订 §2)。
 */
private const val KEYBOARD_MIN_OCCLUDED_FRACTION = 0.15f

/**
 * 键盘可见性状态(净室重写;Q1-B 处置 0c263698——旧件为逐行移植,本件只重述行为:
 * 以全局布局监听比较"根高 - 可见帧底"与阈值,随宿主 View 生命周期装卸)。
 *
 * 判定在回调线程外无副作用,读侧经 [State] 订阅;composer 键盘/面板互斥等调用点
 * 只依赖"可见性随键盘出入翻转"这一行为,不依赖实现。
 */
@Composable
fun rememberKeyboardVisibleState(): State<Boolean> {
    val view = LocalView.current
    val keyboardVisible = remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val visibleFrame = Rect()
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            val rootHeight = view.rootView.height
            if (rootHeight == 0) {
                return@OnGlobalLayoutListener
            }
            view.getWindowVisibleDisplayFrame(visibleFrame)
            keyboardVisible.value = rootHeight - visibleFrame.bottom >
                rootHeight * KEYBOARD_MIN_OCCLUDED_FRACTION
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        onDispose {
            view.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        }
    }
    return keyboardVisible
}
