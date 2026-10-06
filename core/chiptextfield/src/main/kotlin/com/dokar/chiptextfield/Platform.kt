package com.dokar.chiptextfield

import androidx.compose.ui.text.PlatformTextStyle

// vendor 注记(S10/T10.4):上游为 expect/actual(commonMain/androidMain),本模块是
// 纯 android 库(非 MPP),合并为单文件普通声明,实现取上游 androidMain actual。

suspend fun awaitFrame() {
    kotlinx.coroutines.android.awaitFrame()
}

internal val DefaultPlatformTextStyle: PlatformTextStyle
    get() = PlatformTextStyle()
