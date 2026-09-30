package dev.bipinnatus.messaging.core.designsystem

import androidx.compose.material3.Typography

/**
 * 排版基线:直接采用 Material 3 默认 Typography(全部 15 个文字槽位取 M3 出厂值)。
 * 后续阶段再按产品视觉规范逐槽位覆盖,保持集中单点定义、经 [BugleTheme] 注入。
 */
val BugleTypography = Typography()
