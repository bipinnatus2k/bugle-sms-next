package dev.bipinnatus.messaging.core.domain

/**
 * 前台服务执行窗口(phase-3 Y2,ADR-0002 决定 3):实际调用 telephony 前升起、跑完
 * [block] 即撤的短窗口。国产 ROM 上无前台可见性的后台进程会被激进击杀,回执等待期
 * (旧 Action worker 的阻塞 wait)是最脆弱段——本窗口保证发送尝试活在一个可被系统与
 * 用户看见的前台生命周期里。
 *
 * API 分档(ADR-0002 决定 3,实现位于 :core:data):
 *  - API 34+:`shortService` 类型(≤3 分钟不可续 ⇒ 显式超时预算——生产装配已把
 *    [QueueEngineLimits.SEND_HARD_TIMEOUT_MS] clamp 到 DataModule SHORT_SERVICE_SEND_TIMEOUT_MS
 *    = 165s,S10/T10.7 定案);
 *  - API 26–33:`dataSync` 类型(ADR-0002 同款分档;Service 注册已落地,S7b L4)。
 *
 * Zero-Android 接口:调用方(引擎)不感知 Service/Intent/Notification 细节;测试注入
 * 假窗口(记录进出、可直接执行 block)。
 */
interface FgsWindow {
    /**
     * 在前台服务窗口内执行 [block],block 结束(或抛出/取消)即收窗口。
     *
     * @param subId 发送所用订阅(窗口通知与 Service 路由的语境;窗口实现可按 subId
     *              复用/合并窗口,但不得在窗口未开时执行 block)。
     * @return block 的返回值(透传)。
     * @throws 实现允许在窗口无法升起(启动限制/配额)时抛出——引擎侧把窗口失败等同
     *         发送失败处理(落 AWAITING_RETRY 语义),因此实现应尽量把可预期失败转为
     *         正常返回由调用方裁决,只对真正不可恢复的启动错误抛出。
     */
    suspend fun <T> inSendWindow(subId: Int, block: suspend () -> T): T
}
