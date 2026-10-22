/**
 * 聊天 UI 尺寸令牌(规格 ①)。
 *
 * provenance 的证据用**可检索锚**(字面量片段 + 文件),不用行号——行号会因任何一次无关
 * 编辑而漂移(规格 ② 迁移头像时一次漂了 12 条),而 KDoc 的契约是"打开就对得上"。
 * 核验:`git grep -nF "<锚片段>" -- <文件>` 命中数 > 0。数值快照本身留在
 * `docs/spec/01-*.md` / `02-*.md` 的迁移表里,那是时间切片,过期了不去动代码。
 */

package dev.bipinnatus.messaging.core.designsystem

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 间距刻度。全部 provenance = `current-code`:除 `none` 外的五档是 feature 模块现存
 * 字面量的并集里真正在用的档。
 *  4dp  = ConversationScreen.kt 的 `spacedBy(4.dp)`
 *  8dp  = ConversationScreen.kt 的 `PaddingValues(8.dp)` 与 `padding(8.dp)`
 *  12dp = ConversationScreen.kt 的 `RoundedCornerShape(12.dp)`,
 *         ContactPickerScreen.kt 的 `padding(start = 12.dp)`(头像到文案)
 *  16dp = ContactPickerScreen.kt / PeopleAndOptionsScreen.kt /
 *         BlockedParticipantsScreen.kt / MediaPickerPanel.kt 的 `horizontal = 16.dp`,
 *         SettingsScreens.kt 的 `padding(start = 16.dp, top = 16.dp`
 *  24dp = ConversationListScreen.kt 侧滑背景层的 `horizontal = 24.dp`
 *
 * 新增档位前先看这里能不能复用;能复用就不要开新档。
 */
object MessagingSpacing {
    val none: Dp = 0.dp
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
}

/**
 * 圆角半径(Dp 形态,供需要非对称圆角的调用点自行组装 Shape,
 * 如气泡聚簇的"内侧小圆角/外侧大圆角")。
 */
object MessagingCorner {
    /** 气泡主体。provenance = `current-code`(ConversationScreen.kt 的 `RoundedCornerShape(12.dp)`)。 */
    val bubble: Dp = 12.dp

    /**
     * 聚簇内部相邻气泡的圆角。provenance = `us`(聚簇分组是规格 ③ 的新行为,
     * 数值 4dp 取"明显小于主体、又不贴成直角"的档;③ 落地后允许视觉微调)。
     */
    val bubbleClustered: Dp = 4.dp

    /** 气泡内附件缩略图。provenance = `current-code`(ConversationScreen.kt 图片附件的 `clip(RoundedCornerShape(8.dp))`)。 */
    val attachment: Dp = 8.dp

    /** 更小的行内缩略图。provenance = `current-code`(ConversationScreen.kt 的 `clip(RoundedCornerShape(6.dp))`)。 */
    val thumbnail: Dp = 6.dp

    /**
     * 收件人/附件 chip。provenance = `structure:stream`(chip 高度 32dp 的
     * 全圆角观感来自被参考实现的交互结构,32/2=16 这个数是按我们的 chip 高度推的)。
     */
    val chip: Dp = 16.dp
}

/** 由 [MessagingCorner] 组装的现成 Shape。不要在调用点重新手写 RoundedCornerShape。 */
object MessagingShapes {
    val bubble: Shape = RoundedCornerShape(MessagingCorner.bubble)
    val bubbleClustered: Shape = RoundedCornerShape(MessagingCorner.bubbleClustered)
    val attachment: Shape = RoundedCornerShape(MessagingCorner.attachment)
    val thumbnail: Shape = RoundedCornerShape(MessagingCorner.thumbnail)
    val chip: Shape = RoundedCornerShape(MessagingCorner.chip)
    val avatar: Shape = CircleShape
}

/**
 * 头像尺寸档,由 `:core:chatui` 的 `ChatAvatar(size = ...)` 消费(规格 ②)。
 * `ChatAvatar` 的 size 参数无默认值:调用点必须显式选档,不写裸 `.dp` 字面量。
 *
 * 证据锚 = 令牌使用点本身:`git grep -n "MessagingAvatarSize.<档>" -- feature`。
 * 各档**数值**是迁移前调用点本意请求的尺寸(迁移前的行号快照见 `docs/spec/02-*.md` 第 7 节)。
 */
object MessagingAvatarSize {
    /** 会话列表行 + 会话选择页行(锚命中 2 处)。provenance = `current-code`(44dp 请求值)。 */
    val list: Dp = 44.dp

    /** 名单类行:选人页 / 已拦截列表 / 参与者行(锚命中 3 处)。provenance = `current-code`(40dp 请求值)。 */
    val picker: Dp = 40.dp

    /** 收件人 chip 内的 leading 头像(规格 ② 新增档;锚命中 1 处)。provenance = `current-code`(18dp 请求值)。 */
    val chip: Dp = 18.dp

    /**
     * 会话屏气泡旁,规格 ③ 起用、当前零调用点。provenance = `us`——退役头像内部把两个分支
     * 分别硬编码成 28dp(人像字形)与 37dp(首字母圆盘),本档取前者作起点;③ 落地后微调。
     */
    val bubble: Dp = 28.dp

    /** 参与者详情页,规格 ⑥ 起用、当前零调用点。provenance = `us`,⑥ 的起点值,届时可能再调。 */
    val info: Dp = 96.dp
}

/**
 * 群聊头像叠层几何(规格 ②b)。外框恒等于调用点传入的 MessagingAvatarSize 档,
 * 内部只按这里的人数与比例切分——不在 chatui 里写裸数字,也不从 size 之外取宽度。
 */
object MessagingAvatarStack {
    /** 最多展开的层数。provenance = `us`(超出者由 +N 徽标代表;4 层在 list 档只剩 17dp 盘,首字母不可读)。 */
    const val maxLayers: Int = 3

    /** 层直径相对外框 size 的比例。provenance = `us`(0.62 使 3 层 + 1 徽标恰好在 44dp 外框里各得 5.6dp 叠压)。②b 落地后允许视觉微调。 */
    val layerRatio: Float = 0.62f

    /** 层间分隔环宽度。provenance = `us`(叠盘相邻需要边界;2dp 取 Icons 默认的 1/12 观感)。 */
    val ringWidth: Dp = 2.dp
}

/**
 * 列表行侧滑(reveal-in-place)几何。结构属于规格 ⑦:行内容平移、背景动作层从边缘揭示。
 */
object MessagingSwipe {
    /**
     * 触发阈值。provenance = `current-code` + `m3-default`:
     * 现存 `private val SwipeThreshold = 56.dp`(ConversationListScreen.kt)是死常量,
     * 实际生效的是 m3 默认 positionalThreshold,其值同为 56dp——即观感不变,
     * 但阈值从此由我们掌控。(m3 那个 56dp 属仓库外默认值,见 ① 的裁决 R12。)
     */
    val threshold: Dp = 56.dp

    /** 动作图标与行边缘的内缩。provenance = `current-code`(ConversationListScreen.kt 的 `horizontal = 24.dp`)。 */
    val backgroundPadding: Dp = 24.dp

    /** 动作图标边长。provenance = `m3-default`(Icon 默认 24dp)。 */
    val iconSize: Dp = 24.dp
}
