package dev.bipinnatus.messaging.core.domain

/**
 * 引擎可注入时钟(phase-3 Y2):替代散布旧码的 `System.currentTimeMillis()` 直调
 * (ProcessPendingMessagesAction.java:204/233、SendMessageAction.java:107、
 * FixupMessageStatusOnStartupAction 的时间戳等),使重发窗口/硬超时/退避全部可被
 * 假时钟驱动测试(注入时钟的时间推进 = W1d 报告 §3 的既定抓手)。
 *
 * 纯 JVM,零 Android;与 X4 已采用的 java.time.Clock 同职,本接口按 Y2 票面命名收敛
 * 进引擎依赖面(值语义、无时区概念——引擎只用毫秒时间戳)。
 */
fun interface EngineClock {
    /** 当前引擎时刻(毫秒;与旧 System.currentTimeMillis() 同一参照系)。 */
    fun nowMillis(): Long
}

/** 生产默认:系统墙钟(旧码行为)。 */
val SystemEngineClock: EngineClock = EngineClock { System.currentTimeMillis() }
