package dev.bipinnatus.messaging.core.domain

/**
 * 队列常驻通知(phase-3 Y2,ADR-0002 决定 4"温和 ii 版"):存在未完成 Pending Message
 * 时显示低重要性常驻通知,队列清空即撤。实现位于 :core:data(NotificationChannel 化);
 * 本接口零 Android 依赖。
 *
 * **该通知不作为可关闭的功能开关(用户决策,ADR-0002 决定 4 原文)**:国产 ROM 上关掉
 * 它等于放弃前台服务可见性(FGS 必须伴随通知)。因此本接口与引擎**解耦**——
 * 通知只是队列状态的状态展示面,用户在系统设置里关闭通知渠道**不改变引擎行为**
 * (队列照常收发);取而代之,应用层(Y3+/UI 票)在检测到渠道被关闭时应提示用户改为
 * "静默/最小化"而非禁用。任何未来代码不得以"通知被关闭"作为暂停/停止引擎的条件。
 */
interface QueueNotifier {
    /**
     * 队列非空:显示/更新常驻通知(内容含当前深度 [depth];低重要性、进行中样式、
     * 常驻不可滑除——队列清空前它是真实状态的投影)。[depth] <= 0 时等价 [clear]
     * (引擎总是以刚观测到的深度调用,空队列误调安全)。
     */
    suspend fun showQueueActive(depth: Int)

    /** 队列清空:撤除常驻通知(幂等)。 */
    suspend fun clear()
}
