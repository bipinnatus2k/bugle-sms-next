package dev.bipinnatus.messaging.feature.mediapicker

/**
 * 面板展开状态(纯逻辑,Robolectric 可测)。语义对齐 legacy MediaPickerPanel:
 *  - 半屏 = 默认 chooser 高度(旧 R.dimen.mediapicker_default_chooser_height = 215dp
 *    内容 + tabstrip);
 *  - 全屏 = 整屏(旧 setFullScreenView;横屏强制全屏,requiresFullScreen
 *    MediaPickerPanel.java:268-269);
 *  - CLOSED = 面板收起(旧 setExpanded(false))。
 */
enum class MediaPickerExpansion {

    /** 半屏(默认展开档)。 */
    HALF,

    /** 全屏(上滑/横屏进入)。 */
    FULL,

    /** 收起(面板不可见)。 */
    CLOSED,
}

/**
 * fling 收档判定(纯函数,移植 legacy MediaPickerPanel.TouchHandler ACTION_UP 分支,
 * MediaPickerPanel.java:477-505):
 *  - 向上(yVelocity < 0)且当前半屏 → 全屏;当前全屏不动(旧 handled=false 回弹);
 *  - 向下且速度 ≥ [bigFlingVelocity] → 收起(旧 mFullScreen && yVelocity >
 *    mBigFlingThresholdPx → setExpanded(false));
 *  - 向下其余速度:全屏 → 回半屏;半屏 → 收起。
 *
 * @param upward         拖拽方向(true = 向上,yVelocity < 0)
 * @param velocity       释放速度绝对值(px/s,调用方负责换算阈值)
 * @param flingVelocity  旧 R.dimen.mediapicker_fling_threshold = 150dp/s 换算值
 * @param bigFlingVelocity 旧 R.dimen.mediapicker_big_fling_threshold = 1000dp/s 换算值
 * @return 目标档;null = 维持原档(动画回弹)。
 */
fun resolveFlingExpansion(
    current: MediaPickerExpansion,
    upward: Boolean,
    velocity: Float,
    flingVelocity: Float,
    bigFlingVelocity: Float,
): MediaPickerExpansion? {
    if (velocity < flingVelocity) return null
    return when {
        upward -> if (current == MediaPickerExpansion.HALF) MediaPickerExpansion.FULL else null
        velocity >= bigFlingVelocity -> MediaPickerExpansion.CLOSED
        current == MediaPickerExpansion.FULL -> MediaPickerExpansion.HALF
        current == MediaPickerExpansion.HALF -> MediaPickerExpansion.CLOSED
        else -> null
    }
}
