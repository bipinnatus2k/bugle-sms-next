package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import coil3.compose.SubcomposeAsyncImage
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes

/**
 * 头像原语(规格 ②):照片(Coil 圆形裁剪)或两条兜底字形(镂空首字母圆盘 / 通用人像)。
 *
 * @param name 联系人显示名或号码;可为 null。只用于兜底分支的选择与首字母取值。
 * @param photoUri 头像 URI 字符串(`content://` 本地缩略图;legacy 群聊 tile URI 也接受,
 *   解析失败即落兜底)。null = 无照片。
 * @param size 直径,**无默认值**:调用点必须显式传 `:core:designsystem` 的
 *   `MessagingAvatarSize.*` 令牌之一(list / picker / chip / bubble / info)。本组件内部
 *   对 `size` 生效,三条渲染分支的度量恒等于它;不接受裸 `.dp` 字面量。
 * @param modifier **不得携带尺寸**——padding / testTag / clickable 都可以,写
 *   `Modifier.size(...)` 即违约(尺寸唯一出处是 [size],这正是本组件取代旧头像硬编码
 *   尺寸的缘由)。
 *
 * 无障碍:三条分支的 `contentDescription` 一律 null——头像旁边就是姓名文本,再给字形
 * 加语义标签会让 TalkBack 重复朗读同一信息(`us` 决策)。
 */
@Composable
fun ChatAvatar(
    name: String?,
    photoUri: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (photoUri != null) {
        SubcomposeAsyncImage(
            model = photoUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(MessagingShapes.avatar),
            loading = { AvatarFallback(name = name, size = size) },
            error = { AvatarFallback(name = name, size = size) },
        )
    } else {
        AvatarFallback(name = name, size = size, modifier = modifier)
    }
}

/**
 * 兜底分支二选一(B2 / B3):[initialsOf] 给出首字母就画镂空圆盘,否则画通用人像字形。
 * 度量同样恒等于 [size]。
 */
@Composable
private fun AvatarFallback(
    name: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val initial = initialsOf(name)
    if (initial != null) {
        InitialsDisc(initial = initial, size = size, modifier = modifier)
    } else {
        Icon(
            imageVector = Icons.Default.AccountCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = modifier.size(size),
        )
    }
}

/**
 * 镂空首字母圆盘(B2):实心圆 + 用 `BlendMode.Clear` 把字形擦成负空间。
 *
 * 镂空而非"实底 + 不透明文字"是规格 ② D3 的决定:负空间字形与通用人像字形里的负空间
 * 是同一套视觉语言,两条兜底分支才成套。代价是这层文字对 TalkBack 不可读、也不可用
 * 文本断言命中,所以兜底分支的判定被抽成纯函数 [initialsOf] 单测,Compose 面只断言度量。
 *
 * 参数只有 [initial] / [size] / [modifier]:旧头像组件暴露的底色、文字样式、字号比例
 * 三个注入旋钮在这里一律不开放(规格 ② 5.4)——今天只有一个调用形状,留着就是三个
 * 不会被改的旋钮。
 */
@Composable
private fun InitialsDisc(
    initial: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val sizePx = with(density) { size.toPx() }
    val fontSize = with(density) { (size * LETTER_RATIO).toSp() }
    // DrawScope 不是 composable 作用域,主题取色与字型必须在组合期先读出来。
    val discColor: Color = MaterialTheme.colorScheme.primary
    val letterStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = fontSize)

    Canvas(
        modifier = modifier
            .size(size)
            // 离屏合成是 BlendMode.Clear 只作用于本 Canvas 的前提,不可省。
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
    ) {
        val radius = sizePx / 2f
        val center = Offset(radius, radius)

        drawCircle(color = discColor, radius = radius, center = center)

        val measured = textMeasurer.measure(text = initial, style = letterStyle, maxLines = 1)
        val topLeft = Offset(
            x = center.x - measured.size.width / 2f,
            y = center.y - measured.size.height / 2f,
        )
        val circlePath = Path().apply {
            addOval(Rect(left = 0f, top = 0f, right = sizePx, bottom = sizePx))
        }

        clipPath(circlePath) {
            drawText(textLayoutResult = measured, topLeft = topLeft, blendMode = BlendMode.Clear)
        }
    }
}

/**
 * 兜底分支选择(规格 ② 5.3)。纯函数,`internal` 以便脱离 Compose 面单测。
 *
 * 顺序判定:
 * 1. `name == null` → null
 * 2. `name.trim()` 为空 → null
 * 3. `name.trim()` 是纯号码(可选前导 `+`、首位数字、其后数字或空格/制表符)→ null
 * 4. 否则 → `trimmed.take(1).uppercase()`(只取一个码点)
 *
 * 判定条件 provenance = `current-code`:继承自本仓 `:core:components` 头像实现里的
 * 号码正则(该实现随规格 ② 退役,首见 commit `07d0f7c1`)。两点有意的收紧:
 * 先 `trim()` 再判定(规格 ② D6,带首尾空格的纯号码从此落人像字形而不是首字母),
 * 以及一律用与 locale 无关的 `String.uppercase()`(规避土耳其语 I 一类问题)。
 */
internal fun initialsOf(name: String?): String? {
    if (name == null) return null
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    if (PHONE_ONLY.matches(trimmed)) return null
    return trimmed.take(1).uppercase()
}

/** 纯号码形态:可选前导 `+`(允许其后空白)、首位数字、其后数字或空格/制表符。 */
private val PHONE_ONLY = Regex("^[+]?[ \\t]*[0-9][0-9 \\t]*$")

/**
 * 字形字号相对圆盘直径的比例。provenance = `current-code`:沿用本仓 `:core:components`
 * 头像实现退役前的 0.7 取值(规格 ② 5.4,本票唯一沿用的数值常量)。
 */
private const val LETTER_RATIO = 0.7f
