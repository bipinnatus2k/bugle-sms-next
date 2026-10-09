package dev.bipinnatus.messaging.core.components

import androidx.annotation.Px
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.rememberAsyncImagePainter
import coil3.compose.rememberConstraintsSizeResolver
import coil3.request.ImageRequest

/**
 * 联系人头像(S2.1):照片(Coil 加载本地 content:// 缩略图)**圆形裁剪**;无照片/加载中/
 * 加载失败一律回退首字母圆底(旧 AvatarView 的首字母兜底语义)。尺寸由调用方经
 * [modifier] 给出(列表行 44dp、chip 内 18dp 等)。
 *
 * 圆裁注记(2026-10-10):照片分支必须显式 clip——此前 icon 列恒为加载必败的
 * legacy tile URI,只会走 loading/error 的首字母兜底(自带圆形),缺 clip 不可见;
 * v3→v4 迁移回填真照片后裸方图暴露,故补 CircleShape。
 */
@Composable
fun ContactAvatar(
    name: String?,
    photoUri: String?,
    modifier: Modifier = Modifier,
) {
    if (photoUri != null) {
        SubcomposeAsyncImage(
            model = photoUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(CircleShape),
            loading = { AvatarInitial(modifier = modifier,name = name) },
            error = { AvatarInitial(modifier = modifier,name = name) },
        )
    } else {
        AvatarInitial(modifier = modifier, name = name)
    }
}

@Composable
private fun AvatarInitial(
    modifier: Modifier = Modifier,
    name: String?
) {
    if (name == null || name.matches("^(?:\\+[ \\t]*)?\\d(?:[ \\t]*\\d)*$".toRegex())) {
//        Box(modifier = modifier) {
        Icon(
            imageVector = Icons.Default.AccountCircle,
            modifier = modifier.size(28.dp),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
//        }
    } else {
        HollowTextAvatar(
            modifier = modifier.wrapContentSize(),
            text = name.trim().take(1).uppercase(),
            backgroundColor = MaterialTheme.colorScheme.primary,
            size = 37.dp,
            fontSizeRatio = 0.7f
        )
    }

}

@Composable
fun HollowTextAvatar(
    text: String,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    fontSizeRatio: Float = 0.4f, // 文字大小相对头像直径的比例
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val sizePx = with(density) { size.toPx() }
    val fontSize: TextUnit = with(density) { (size * fontSizeRatio).toSp() }

    Canvas(
        modifier = modifier
            .size(size)
            // 关键：离屏合成，让 BlendMode.Clear 只影响当前 Canvas
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        val radius = sizePx / 2f
        val center = Offset(radius, radius)

        // 1. 画圆形背景
        drawCircle(
            color = backgroundColor,
            radius = radius,
            center = center
        )

        // 2. 测量文字
        val layoutResult = textMeasurer.measure(
            text = text,
            style = textStyle.copy(fontSize = fontSize),
            maxLines = 1
        )

        // 3. 计算文字左上角，让文字在圆心中间
        val textTopLeft = Offset(
            x = center.x - layoutResult.size.width / 2f,
            y = center.y - layoutResult.size.height / 2f
        )

        // 4. 限制只在圆形区域内操作
        val circlePath = Path().apply {
            addOval(
                Rect(
                    left = 0f,
                    top = 0f,
                    right = sizePx,
                    bottom = sizePx
                )
            )
        }

        // 5. 用 Clear 模式绘制文字：文字区域被擦成透明，形成镂空
        clipPath(circlePath) {
            drawText(
                textLayoutResult = layoutResult,
                topLeft = textTopLeft,
                blendMode = BlendMode.Clear
            )
        }
    }
}

@Preview()
@Composable
fun AvatarPreview() {
    MaterialTheme() {
        Surface {
            Row {
                val url = "https://developer.android.google.cn/_static/android/images/logo-wechat.png?hl=zh-cn"
                ContactAvatar(
                    modifier = Modifier
                        .size(45.dp), name = "Wechat 66", photoUri = url
                )
                ContactAvatar(
                    modifier = Modifier
                        .size(45.dp), name = "Test", photoUri = null
                )
                ContactAvatar(modifier = Modifier.size(45.dp), name = "+86 139 6000 3000", photoUri = null)
            }
        }

    }
}
