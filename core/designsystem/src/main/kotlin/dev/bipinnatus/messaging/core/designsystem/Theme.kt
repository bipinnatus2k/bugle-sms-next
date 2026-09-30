package dev.bipinnatus.messaging.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * 应用级 Material 3 主题(Bugle 品牌入口)。
 *
 * 配色取色顺序:
 *  1. [dynamicColor] 为 true 且设备支持动态取色 —— material3 的动态取色
 *     (isDynamicColorAvailable)自 S / API 31 起才可用,此处用 SDK_INT 显式门控,
 *     走 dynamicLightColorScheme / dynamicDarkColorScheme;
 *  2. 否则回退到 [LightColors] / [DarkColors] 静态 scheme,按 [darkTheme] 切换明暗。
 *
 * 排版固定注入 [BugleTypography]。
 *
 * @param darkTheme    是否深色模式,默认跟随系统。
 * @param dynamicColor 是否启用 Material You 动态取色,默认开启(仅 Android 12+)。
 * @param content      主题作用域内的 Composable 内容。
 */
@Composable
fun BugleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = BugleTypography,
        content = content,
    )
}
