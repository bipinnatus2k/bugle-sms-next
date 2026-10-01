package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 引擎常量表测试(phase-3 Y2):默认值与旧码常量逐一对值(移植正确性)与退避曲线
 * (5s→10s→…翻倍、封顶 2h,ProcessPendingMessagesAction.register 的 do-while 倍增)。
 * 纯 JUnit(:core:domain 零 Android 红线内的既有测试形态)。
 */
class QueueEngineLimitsTest {

    @Test
    fun constants_matchLegacyValues() {
        // BugleGservicesKeys.MESSAGE_RESEND_TIMEOUT_MS_DEFAULT(:40)
        assertEquals(20L * 60L * 1000L, QueueEngineLimits.RESEND_WINDOW_MS)
        // BugleGservicesKeys.INITIAL_MESSAGE_RESEND_DELAY_MS_DEFAULT(:30)
        assertEquals(5_000L, QueueEngineLimits.RETRY_BACKOFF_INITIAL_MS)
        // BugleGservicesKeys.MAX_MESSAGE_RESEND_DELAY_MS_DEFAULT(:35)
        assertEquals(2L * 60L * 60L * 1000L, QueueEngineLimits.RETRY_BACKOFF_MAX_MS)
        // SendMessageAction.MAX_SMS_RETRY(:67)/ MmsUtils(:96)
        assertEquals(3, QueueEngineLimits.MAX_SEND_RETRIES)
        // BugleGservicesKeys.SMS_SEND_TIMEOUT_IN_MILLIS_DEFAULT(:50)
        assertEquals(5L * 60L * 1000L, QueueEngineLimits.SEND_HARD_TIMEOUT_MS)
    }

    @Test
    fun backoff_doublesFromInitial_andCapsAtMax() {
        assertEquals(5_000L, QueueEngineLimits.backoffDelayMs(1))
        assertEquals(10_000L, QueueEngineLimits.backoffDelayMs(2))
        assertEquals(20_000L, QueueEngineLimits.backoffDelayMs(3))
        assertEquals(40_000L, QueueEngineLimits.backoffDelayMs(4))
        // 封顶 2h(旧循环条件 nextDelay < max 的等价形态)
        assertEquals(QueueEngineLimits.RETRY_BACKOFF_MAX_MS, QueueEngineLimits.backoffDelayMs(100))
        // 防御:非正尝试数取初值(首尝试立即重试的旧 getNextRetry 基线)
        assertEquals(QueueEngineLimits.RETRY_BACKOFF_INITIAL_MS, QueueEngineLimits.backoffDelayMs(0))
    }

    @Test
    fun config_defaultsMirrorLimits() {
        val config = QueueEngineConfig()
        assertEquals(QueueEngineLimits.SEND_HARD_TIMEOUT_MS, config.sendTimeoutMs)
        assertEquals(QueueEngineLimits.RESEND_WINDOW_MS, config.resendWindowMs)
        assertEquals(QueueEngineLimits.MAX_SEND_RETRIES, config.maxSendRetries)
        assertEquals(true, config.healDownloading) // Z2(phase-4):MMS 下载车道在位,冻结解冻
    }
}
