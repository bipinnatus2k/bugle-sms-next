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
 * 间距刻度。全部 provenance = `current-code`:除 `none` 外的六档是 feature 模块现存
 * 字面量的并集里真正在用的档。
 *  2dp  = S15 T15.3a 收档:GalleryTab.kt 的 `PaddingValues(2.dp)` / `spacedBy(2.dp)`(网格缝)、
 *         SettingsScreens.kt RadioRow 的 `vertical = 2.dp`、MessageActions.kt 详情行的
 *         `padding(vertical = 2.dp)`(锚 = `git grep -n "MessagingSpacing.xxs" -- feature`)
 *  4dp  = ConversationScreen.kt 的 LazyColumn `verticalArrangement = Arrangement.spacedBy(4.dp)`
 *         (composer 与 SIM 行的两处同值字面量已随规格 ⑤ 收进令牌;令牌使用锚 =
 *         `git grep -n "MessagingComposer.gap" -- core/chatui feature`)
 *  8dp  = ConversationScreen.kt 的 LazyColumn `PaddingValues(8.dp)`
 *         (composer 的 `padding(8.dp)` 已随规格 ⑤ 收进令牌;令牌使用锚 =
 *         `git grep -n "MessagingComposer.verticalPadding" -- core/chatui feature`;
 *         气泡内边距那一半随规格 ③ 移进 `ChatBubble.kt`,改述为令牌使用点)
 *  12dp = ContactPickerScreen.kt 的 `padding(start = 12.dp)`(头像到文案)
 *  16dp = ContactPickerScreen.kt / PeopleAndOptionsScreen.kt /
 *         BlockedParticipantsScreen.kt / MediaPickerPanel.kt 的 `horizontal = 16.dp`,
 *         SettingsScreens.kt 的 `padding(start = 16.dp, top = 16.dp`
 *  24dp = `git grep -n "MessagingSwipe.backgroundPadding" -- core/chatui`(消费点即该令牌;
 *         侧滑背景层原来那个 `horizontal = 24.dp` 字面量已随 ⑦ §8.1 收进令牌,工作区不再可 grep,
 *         原值快照记在 ⑦ §3.2)
 *
 * 新增档位前先看这里能不能复用;能复用就不要开新档。
 */
object MessagingSpacing {
    val none: Dp = 0.dp

    /** 极小缝(网格缝/单选行与详情行的垂向内缩)。provenance = `current-code`,锚见文件头 2dp 条。 */
    val xxs: Dp = 2.dp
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
    /**
     * 气泡主体。provenance = `current-code`,证据锚 = 令牌使用点
     * (`git grep -n "MessagingCorner.bubble" -- core/chatui`,读它的是 `ChatBubble.kt` 的角组装);
     * 原字面量 `RoundedCornerShape(12.dp)` 由规格 ③ 收口,快照见 ③ §3.10。
     */
    val bubble: Dp = 12.dp

    /**
     * 聚簇内部相邻气泡的圆角。provenance = `us`(聚簇分组是规格 ③ 的新行为,
     * 数值 4dp 取"明显小于主体、又不贴成直角"的档;③ 落地后允许视觉微调)。
     * 第一个调用点 = `ChatBubble.kt` 的尾角组装(③ D8),关系由 ③ §10.1 T8 锁。
     */
    val bubbleClustered: Dp = 4.dp

    /**
     * 气泡内附件缩略图。provenance = `current-code`,锚 = 使用点
     * (`git grep -nF "clip(MessagingShapes.attachment)" -- feature/conversation`)。
     */
    val attachment: Dp = 8.dp

    /**
     * 更小的行内缩略图。provenance = `current-code`,锚 = 使用点
     * (`git grep -nF "clip(MessagingShapes.thumbnail)" -- feature/conversation`)。
     */
    val thumbnail: Dp = 6.dp

    /**
     * 收件人/附件 chip。provenance = `structure:stream`(chip 高度 32dp 的
     * 全圆角观感来自被参考实现的交互结构,32/2=16 这个数是按我们的 chip 高度推的)。
     * 第一个生产调用点 = `ChatChipRow.kt` 的 `MessagingShapes.chip`(规格 ⑤;锚 =
     * `git grep -nF "MessagingShapes.chip" -- core/chatui/src/main`)。
     */
    val chip: Dp = 16.dp

    /**
     * 图库网格单元。provenance = `current-code`,锚 = 使用点
     * (`git grep -nF "MessagingShapes.galleryCell" -- feature/mediapicker`);
     * 原字面量 `RoundedCornerShape(4.dp)` 随 S15 T15.3a 收口。
     */
    val galleryCell: Dp = 4.dp
}

/** 由 [MessagingCorner] 组装的现成 Shape。不要在调用点重新手写 RoundedCornerShape。 */
object MessagingShapes {
    val bubble: Shape = RoundedCornerShape(MessagingCorner.bubble)
    val bubbleClustered: Shape = RoundedCornerShape(MessagingCorner.bubbleClustered)
    val attachment: Shape = RoundedCornerShape(MessagingCorner.attachment)
    val thumbnail: Shape = RoundedCornerShape(MessagingCorner.thumbnail)
    val chip: Shape = RoundedCornerShape(MessagingCorner.chip)
    val galleryCell: Shape = RoundedCornerShape(MessagingCorner.galleryCell)
    val avatar: Shape = CircleShape

    /**
     * 百分比全圆角(胶囊)。provenance = `current-code`,锚 =
     * `git grep -nF "MessagingShapes.pill" -- core/chatui`;原字面量
     * `RoundedCornerShape(50)`(50 = 百分比,不是 dp)随 S15 T15.3a 收口。
     * 它是**百分比**圆角,不对应任何 [MessagingCorner] 的 Dp 档——契约测试里单列。
     */
    val pill: Shape = RoundedCornerShape(50)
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
     * 会话屏气泡旁:**③ 未消费,待产品裁**(③ §13.2 R-2——气泡旁画不画头像、群聊画谁是产品
     * 决定,且要与 ②b 的 `avatarTilesOf` 投影一起设计)。provenance = `us`——退役头像内部把两个
     * 分支分别硬编码成 28dp(人像字形)与 37dp(首字母圆盘),本档取前者作起点;启用后微调。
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
     * 触发阈值 = **行至少要让出的距离**(不是指针行程:起手有 16dp 的 `touchSlop` 被吃掉,
     * 不计入让出量)。provenance = `current-code` + `m3-default`:
     * 证据锚 = 本仓令牌消费点本身(`git grep -n "MessagingSwipe.threshold" -- feature`),
     * 数值另由 ⑦ §17.4 T8 的行为测试锁死(让出 55dp 不触发 / 57dp 触发)。
     * (m3 那个 56dp 属仓库外默认值,见 ① 的裁决 R12;⑦ 之后它的**行为**在本仓可测,
     * 不再依赖对 m3 源码的转述。)
     *
     * 下界来自 ⑦-b 实测:foundation 1.12.1 抬手后的落位**只看"离哪个锚点近"**(= revealLimit/2),
     * `positionalThreshold` 在这条路上是死的,组件只能用 `confirmValueChange` 把它**收紧**。
     * 所以 `threshold < revealLimit / 2` 会被静默忽略 —— 不变式 `threshold >= revealLimit / 2`。
     */
    val threshold: Dp = 56.dp

    /**
     * 动作图标与行边缘的内缩。provenance = `current-code`,锚 =
     * `git grep -n "MessagingSwipe.backgroundPadding" -- core/chatui`(消费点即本令牌)。
     * 迁移前那个 `horizontal = 24.dp` 的字面量随 ⑦ §8.1 收进令牌后已不在工作区,
     * 它的原值快照记在 ⑦ §3.2(按 AGENTS.md 第 7 条,带日期的快照留在 docs/spec/ 里允许过期)。
     */
    val backgroundPadding: Dp = 24.dp

    /** 动作图标边长。provenance = `m3-default`(Icon 默认 24dp)。 */
    val iconSize: Dp = 24.dp

    /**
     * 揭示上限 = 锚点离静置位的距离。provenance = `us`:reveal-in-place 是 ⑦ 的新行为,
     * 96dp 让行最多让出 backgroundPadding + iconSize + 一点呼吸(24 + 24 + 余量),
     * 又远小于整行宽,行始终在视线里。不变式:`revealLimit > threshold >= revealLimit / 2`、
     * `revealLimit >= backgroundPadding + iconSize`,以及 `revealLimit == 2 × actionCell`
     * (三条都由 ⑦ §17.4 T9 钉死;第二条下界的理由见 [threshold]。⑦ 落地后允许视觉微调。)
     */
    val revealLimit: Dp = 96.dp

    /**
     * 一侧两个动作时**每格的宽度**。provenance = `us`(⑦-r3 D18)。
     * 推导 = `revealLimit / 2`,同时它是"图标居中后左右各留 [MessagingSpacing.m]"的最小宽
     * (`iconSize 24 + 2 × 12 = 48`)。**不是**读上游常量(P6)。
     * 单动作时它**不出现**在几何里:D20 裁定"一侧只有一个动作就维持今天外观"(底色铺满整条 +
     * 图标距行缘 [backgroundPadding]),所以 [revealLimit] 的四档数字一字不改。
     */
    val actionCell: Dp = 48.dp
}

/**
 * 列表行几何(规格 ⑦ §16:行改为自实现布局,不再铺在 m3 `ListItem` 上,所以这几档
 * 是**本仓唯一**的行内缩/最小高来源)。
 *
 * 使用锚 = `git grep -n "MessagingRow\." -- core/chatui feature`。
 */
object MessagingRow {
    /** 左右内缩。provenance = `us`(⑦-r2 追加裁定"Stream 式新基线":水平 16)。 */
    val horizontalPadding: Dp = MessagingSpacing.l

    /**
     * 上下内缩。provenance = `us`(⑦-r2 追加裁定:垂直 12)。
     * 它同时是尾列 `SpaceBetween` 的可用高度的减项:inner = max(内容, minHeight − 2×这一档)。
     */
    val verticalPadding: Dp = MessagingSpacing.m

    /** 行最小高。provenance = `us`(⑦-r2 追加裁定:minHeight 64,取代 m3 按行数分档的默认高)。 */
    val minHeight: Dp = 64.dp

    /**
     * leading/body 与 body/trailing 之间的缝。provenance = `m3-default`
     * (material3 1.4.0 的 `LeadingContentEndPadding` / `TrailingContentStartPadding` 都是 16dp,
     * 即自实现之前行里的观感;仓库外默认值,理由见 ① 的裁决 R12)。
     */
    val slotGap: Dp = MessagingSpacing.l
}

/**
 * 列表行尾部徽标几何。provenance = `current-code`:数值 = 迁移前本行请求的裸 dp,
 * 原值快照见规格 ⑦ §3.2(那四处字面量已随 ⑦ §8.1 收进令牌,工作区不再可 grep);
 * 使用锚 = `git grep -n "MessagingRowBadge\." -- feature`。
 */
object MessagingRowBadge {
    /** 发送失败图标边长。 */
    val failureIcon: Dp = 18.dp

    /** 未读指示的外圈边长。 */
    val unreadOuter: Dp = 10.dp

    /** 未读指示外圈的环宽。 */
    val unreadRing: Dp = 2.dp

    /** 未读实心点边长。 */
    val unreadDot: Dp = 8.dp
}

/**
 * 气泡几何(规格 ③)。方向、聚簇、宽度、描边都从这里取,
 * 不在 chatui 或 feature 里写裸 dp。
 *
 * 本对象里每个**数值来源就是本票删掉的那条字面量**的令牌,provenance 一律
 * `current-code`,证据锚 = 令牌使用点(`git grep -n "MessagingBubble.<名>"`),
 * 原始字面量与它当时的宿主文件记在 `docs/spec/03-*.md` §3.10 的切片表里。
 */
object MessagingBubble {
    /**
     * 文本气泡最大宽 = 窗口宽的比例。provenance = `us`(取代"长文本一路顶满行":
     * 0.78 留出让出对齐侧与 ② 头像档的呼吸位;③ 落地后允许视觉微调)。
     */
    const val maxWidthFraction: Float = 0.78f

    /** 图片附件位最大宽。provenance = `current-code`(原 ConversationScreen.kt 的 200.dp)。 */
    val attachmentMaxWidth: Dp = 200.dp

    /** 图片附件位最大高。provenance = `current-code`(原 ConversationScreen.kt 的 240.dp)。 */
    val attachmentMaxHeight: Dp = 240.dp

    /** 选中描边宽度。provenance = `current-code`(原 `border(width = 2.dp, …)`)。 */
    val selectionStroke: Dp = 2.dp

    /** 非图片附件行的下缘间隙。provenance = `current-code`(原 `padding(bottom = 2.dp)`)。 */
    val attachmentLabelGap: Dp = 2.dp

    /** 分页未装载占位行高。provenance = `current-code`(原 `Box(…height(56.dp))`)。 */
    val placeholderRowHeight: Dp = 56.dp
}

/**
 * 底部输入区几何(规格 ⑤)。方向、内边距、chip 尺寸都从这里取,
 * 不在 chatui 或 feature 里写裸 dp。
 *
 * 每个**数值来源就是本票删掉的那条字面量**,provenance = `current-code`,
 * 证据锚 = 令牌使用点(`git grep -n "MessagingComposer.<名>"`);
 * 原始字面量与宿主文件记在规格 ⑤ §3 的 E2/E7/E8 行里(时间切片,允许过期)。
 */
object MessagingComposer {
    /** 输入区左右内缩。原 ConversationScreen.kt 的 `padding(8.dp)`。 */
    val horizontalPadding: Dp = MessagingSpacing.s

    /** 输入区上下内缩。同上,与 horizontalPadding 同源。 */
    val verticalPadding: Dp = MessagingSpacing.s

    /** 输入区内三件子节点的间隙,也是待发 chips 行里 chip 之间、chip 内元素之间的间隙
     (原 `Arrangement.spacedBy(4.dp)`;规格 ⑤ 的 `ChatChipRow` 复用同一档,不另开新档)。 */
    val gap: Dp = MessagingSpacing.xs

    /** 输入框最大行数。原 `maxLines = 4,`。provenance = `current-code`,类型是 Int 不是 Dp。 */
    const val maxLines: Int = 4

    /** 账号位标签最大宽。provenance = `us`(取代"整行 FilterChip 一路顶开")。 */
    val accountLabelMaxWidth: Dp = 96.dp
}

/**
 * 附件面板几何(规格 ⑤ 从 `:feature:mediapicker` 的私有常量收上来)。
 * provenance 全部 `current-code`:数值 = 迁移前 mediapicker 私有常量的值,
 * 原锚即那四行 `private val …` 声明(规格 ⑤ §3 E9)。
 */
object MessagingAttachmentPanel {
    /** 半屏态内容区高。原 `private val HALF_CONTENT_HEIGHT: … = 215.dp`。 */
    val halfContentHeight: Dp = 215.dp

    /** 页签条高。原 `private val TAB_STRIP_HEIGHT = 48.dp`。 */
    val tabStripHeight: Dp = 48.dp

    /** 把手高。原 `private val HANDLE_HEIGHT = 16.dp`。 */
    val handleHeight: Dp = 16.dp

    /** 确认条高。原 `private val CONFIRM_BAR_HEIGHT = 48.dp`;`selected` 为空时那一档仍是 0dp,由调用点表达。 */
    val confirmBarHeight: Dp = 48.dp

    /** 上滑进全屏 / 下滑收起的速度阈值,**Float dp**(不是 Dp:它进的是 velocity 比较)。 */
    const val flingThresholdDp: Float = 150f
    const val bigFlingThresholdDp: Float = 1000f
}

/**
 * 待发附件 chip 几何(规格 ⑤)。`MessagingShapes.chip` 的第一个调用点在 `ChatChipRow`。
 */
object MessagingChip {
    /** chip 高。provenance = `structure:stream`(观感来自被参考实现的交互结构,数值由本仓按 32dp 档定)。 */
    val height: Dp = 32.dp

    /** 内边距。原 `AttachmentChipsRow` 里的 `Modifier.padding(6.dp)`(规格 ⑤ §3 E8)。 */
    val innerPadding: Dp = 6.dp

    /** leading 缩略图边长。provenance = `us`(= height 减两倍 innerPadding 的整数档)。 */
    val leadingSize: Dp = 20.dp
}

/**
 * 图库网格几何(S15 T15.3a/T15.5 从 `GalleryTab.kt` 的裸字面量收上来)。
 * provenance = `current-code`(数值 = 迁移前本票删掉的字面量),证据锚 = 令牌使用点
 * (`git grep -n "MessagingGallery\." -- feature/mediapicker`)。
 */
object MessagingGallery {
    /** 网格缝:`contentPadding` 与行/列间距同值。原 `PaddingValues(2.dp)` / `spacedBy(2.dp)`。 */
    val gutter: Dp = MessagingSpacing.xxs

    /** 选中描边宽。原 `border(3.dp, primary)`。 */
    val selectionStroke: Dp = 3.dp

    /** 角标图标边长(视频播放/选中对勾)。原 `size(16.dp)` 两处。 */
    val badgeIconSize: Dp = 16.dp

    /** 选中对勾与白圆底的内缩。原 `padding(2.dp)`。 */
    val checkIconPadding: Dp = MessagingSpacing.xxs

    /**
     * over-image 角标 scrim 的 alpha。provenance = `us`(S15 T15.5 审查推荐:
     * 缩略图上的白色播放/时长角标补半透明黑 scrim,0.4 取"压得住亮图、不糊死缩略图"档)。
     */
    const val scrimAlpha: Float = 0.4f
}

/**
 * 相机页签专属尺寸(S15 T15.3a 从 `CameraTab.kt` 的快门字面量收上来)。
 * provenance = `current-code`,证据锚 = 令牌使用点
 * (`git grep -n "MessagingCamera\." -- feature/mediapicker`)。
 */
object MessagingCamera {
    /** 快门外圈直径。原 `size(64.dp)`。 */
    val shutterDiameter: Dp = 64.dp

    /** 快门内盘直径(拍照态白盘)。原 `size(52.dp)`。 */
    val shutterInnerDisc: Dp = 52.dp
}

/**
 * 选人屏(ContactPickerScreen)行几何(S15 T15.3a 收档)。
 * provenance = `current-code`,证据锚 = 令牌使用点
 * (`git grep -n "MessagingContactPicker\." -- feature/contactpicker`)。
 */
object MessagingContactPicker {
    /** 分页未装载占位行高(快滚条几何)。原 `Box(…height(60.dp))` 两处。 */
    val placeholderRowHeight: Dp = 60.dp

    /** chip 移除钮 × 图标边长。原 `size(14.dp)`。 */
    val closeIconSize: Dp = 14.dp

    /** 联系人行垂向内缩。原 `vertical = 10.dp`。 */
    val contactRowVerticalPadding: Dp = 10.dp
}

/**
 * People & Options 屏行几何(S15 T15.3a 收档)。
 * provenance = `current-code`,证据锚 = 令牌使用点
 * (`git grep -n "MessagingPeopleOptions\." -- feature/conversation`)。
 */
object MessagingPeopleOptions {
    /** 选项行(通知/拉黑/归档/删除)垂向内缩。原 `vertical = 14.dp`。 */
    val optionRowVerticalPadding: Dp = 14.dp

    /** 参与者行垂向内缩。原 `vertical = 10.dp`。 */
    val participantRowVerticalPadding: Dp = 10.dp
}
