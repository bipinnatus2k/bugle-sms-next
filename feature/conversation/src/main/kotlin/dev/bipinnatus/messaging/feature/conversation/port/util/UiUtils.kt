package dev.bipinnatus.messaging.feature.conversation.port.util

import android.widget.Toast

/**
 * 移植兼容:上游 `UiUtils.showToastAtBottom`。上游额外做了一次 Handler 排队与
 * 取消前一条 toast;移植层先用最简实现,真机行为差异在 P4 校准。
 */
internal object UiUtils {
    fun showToastAtBottom(resId: Int) {
        Toast.makeText(PortAppContext.require(), resId, Toast.LENGTH_SHORT).show()
    }

    fun showToastAtBottom(text: CharSequence) {
        Toast.makeText(PortAppContext.require(), text, Toast.LENGTH_SHORT).show()
    }
}
