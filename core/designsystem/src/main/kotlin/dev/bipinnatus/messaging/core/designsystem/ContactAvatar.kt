package dev.bipinnatus.messaging.core.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage

/**
 * 联系人头像(S2.1):照片( Coil 加载本地 content:// 缩略图)圆形裁剪;无照片/加载中/
 * 加载失败一律回退首字母圆底(旧 AvatarView 的首字母兜底语义)。尺寸由调用方经
 * [modifier] 给出(列表行 44dp、chip 内 18dp 等)。
 */
@Composable
fun ContactAvatar(
    name: String?,
    photoUri: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(
            MaterialTheme.colorScheme.secondaryContainer, CircleShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (photoUri != null) {
            SubcomposeAsyncImage(
                model = photoUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(CircleShape),
                loading = { AvatarInitial(name) },
                error = { AvatarInitial(name) },
            )
        } else {
            AvatarInitial(name)
        }
    }
}

@Composable
private fun AvatarInitial(name: String?) {
    if (name == null || name.matches("^(?:\\+[ \\t]*)?\\d(?:[ \\t]*\\d)*$".toRegex())) {
        Icon(
            imageVector = Icons.Filled.AccountCircle,
            modifier = Modifier.size(24.dp),
            contentDescription = null,
//            tint = MaterialTheme.colorScheme.secondaryContainer,
        )
    } else {
        Text(
            modifier = Modifier.wrapContentSize(),
            text = name.trim().take(1).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }

}
